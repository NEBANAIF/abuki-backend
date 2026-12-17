package com.company.erp.debt;

import com.company.erp.common.dto.PageResponse;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.batch.BatchConsumption;
import com.company.erp.batch.ProductBatch;
import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.debt.dto.DebtItemResponse;
import com.company.erp.debt.dto.DebtPaymentRequest;
import com.company.erp.debt.dto.DebtPaymentResponse;
import com.company.erp.debt.dto.DebtRequest;
import com.company.erp.debt.dto.DebtResponse;
import com.company.erp.debt.dto.DebtSummaryResponse;
import com.company.erp.debt.dto.ExchangeQuoteResponse;
import com.company.erp.debt.dto.ExchangeSettlementRequest;
import com.company.erp.bank.BankResolver;
import com.company.erp.finance.FinancialReferenceType;
import com.company.erp.finance.FinancialTransactionService;
import com.company.erp.finance.FinancialTransactionType;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.payment.Payment;
import com.company.erp.payment.PaymentDirection;
import com.company.erp.payment.PaymentReferenceType;
import com.company.erp.payment.PaymentRepository;
import com.company.erp.payment.PaymentMethod;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.security.BranchAccessService;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.company.erp.purchase.PurchaseOrder;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The business's own debts (what we owe). A money repayment does not touch sales, stock, customer loans or the
 * profit figures - repaying principal is not an expense (the goods bought on credit were already costed when they
 * were sold). (Interest you want counted as a cost can be logged as a normal expense.)
 * <p>
 * A supplier credit can also be settled by giving the supplier PRODUCTS (an exchange): the units leave stock
 * (first-in-first-out, through the stock ledger), their agreed value is credited to the debt, and any difference
 * between that value and what they cost us shows up as a gain / loss in the profit figures. Money and exchanges are
 * both rows of debt_payments, so every step stays linked to its original credit and balances stay in one place.
 * <p>
 * Every movement of MONEY in a settlement - a repayment, cash paid next to an exchange, cash a supplier pays back - is
 * also registered as a payment (Payments page, direction OUT or IN) and in the financial ledger.
 */
@Service
@RequiredArgsConstructor
public class DebtService {

    private final DebtRepository debtRepository;
    private final DebtPaymentRepository paymentRepository;
    private final BranchAccessService branchAccessService;
    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final BranchRepository branchRepository;
    private final ProductBatchRepository productBatchRepository;
    private final StockMutationService stockMutationService;
    private final DebtPaymentItemRepository paymentItemRepository;
    /** The Payments page: every movement of money in a settlement is also a row here (see registerMoney). */
    private final PaymentRepository moneyPaymentRepository;
    private final BankResolver bankResolver;
    private final FinancialTransactionService financialTransactionService;
    /** Where the difference goes when goods given to settle a credit were worth more than was owed and was not paid back. */
    private final com.company.erp.loan.LoanService loanService;
    private final com.company.erp.customer.CustomerRepository customerRepository;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager entityManager;

    @Transactional(readOnly = true)
    public PageResponse<DebtResponse> search(BranchAccessService.BranchScope scope, UUID branchId, DebtType type,
                                             DebtStatus status, boolean outstandingOnly,
                                             boolean overdueOnly, String search, Pageable pageable) {
        return PageResponse.of(debtRepository.search(visibleBranchIds(scope, branchId), type, status, outstandingOnly, overdueOnly, search, pageable)
                .map(d -> DebtResponse.from(d, List.of(), List.of())));
    }

    @Transactional(readOnly = true)
    public DebtResponse get(UUID id) {
        return toDetail(find(id));
    }

    @Transactional(readOnly = true)
    public DebtSummaryResponse summary(BranchAccessService.BranchScope scope, UUID branchId) {
        LocalDate today = LocalDate.now();
        BigDecimal borrowed = BigDecimal.ZERO, paid = BigDecimal.ZERO, remaining = BigDecimal.ZERO, overdueRemaining = BigDecimal.ZERO;
        long open = 0, overdue = 0;
        for (Debt d : debtRepository.findVisible(visibleBranchIds(scope, branchId))) {
            if (d.getStatus() == DebtStatus.CANCELLED) {
                continue;
            }
            borrowed = borrowed.add(d.getTotalAmount());
            paid = paid.add(d.getPaidAmount());
            remaining = remaining.add(d.getRemainingAmount());
            if (d.getStatus() != DebtStatus.PAID) {
                open++;
                if (d.getDueDate() != null && d.getDueDate().isBefore(today)) {
                    overdue++;
                    overdueRemaining = overdueRemaining.add(d.getRemainingAmount());
                }
            }
        }
        return new DebtSummaryResponse(borrowed, paid, remaining, overdueRemaining, open, overdue);
    }

    /**
     * Called by PurchaseOrderService, in the same transaction, when a purchase order is bought on credit: records
     * what we owe the supplier. The amount is what is still unpaid, in the local currency (for a global order,
     * (items total - paid now) x exchange rate); shipping cost is not included. Repayments are then recorded on the credit itself.
     */
    @Transactional
    public Debt createForPurchase(PurchaseOrder po, LocalDate dueDate, User creator) {
        // What is still owed: the order total minus anything paid at order time (PARTIAL), in the local currency.
        BigDecimal amount = po.getTotal().subtract(po.getAmountPaid()).multiply(po.getExchangeRate())
                .setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            throw new BusinessRuleViolationException("A purchase with nothing left to pay cannot be bought on credit");
        }
        Debt debt = new Debt();
        debt.setBranch(po.getBranch());
        debt.setLenderName(po.getSupplier().getName());
        debt.setDebtType(DebtType.SUPPLIER_CREDIT);
        debt.setDescription(po.getAmountPaid().signum() > 0
                ? "Purchase " + po.getOrderNumber() + " - balance after paying " + po.getAmountPaid().toPlainString() + " now"
                : "Purchase " + po.getOrderNumber());
        debt.setPrincipalAmount(amount);
        debt.setInterestAmount(BigDecimal.ZERO);
        debt.setTotalAmount(amount);
        debt.setPaidAmount(BigDecimal.ZERO);
        debt.setRemainingAmount(amount);
        debt.setStartDate(po.getOrderDate());
        debt.setDueDate(dueDate);
        debt.setStatus(DebtStatus.OPEN);
        debt.setPurchaseOrder(po);
        debt.setCreatedBy(creator);
        return debtRepository.save(debt);
    }

    /**
     * A credit purchase order is being cancelled. If nothing has been repaid yet the credit is marked CANCELLED (it
     * stays on record but leaves every total); if repayments exist the cancel is refused, because that money has
     * already gone to the supplier.
     */
    @Transactional
    public void cancelForPurchase(PurchaseOrder po) {
        debtRepository.findByPurchaseOrderId(po.getId()).ifPresent(debt -> {
            if (debt.getPaidAmount().signum() > 0) {
                throw new BusinessRuleViolationException("Cannot cancel " + po.getOrderNumber() + ": "
                        + debt.getPaidAmount().toPlainString() + " has already been repaid on its credit "
                        + "(My Credits & Loans)");
            }
            debt.setStatus(DebtStatus.CANCELLED);
            debt.setRemainingAmount(BigDecimal.ZERO);
            debtRepository.save(debt);
        });
    }

    /** One returned product: how many units, at the price the customer paid for each. */
    public record RefundLine(Product product, int quantity, BigDecimal unitValue) {
    }

    /**
     * A returned sale the business has not (fully) refunded or exchanged yet: records what is owed to the customer in
     * My Credits & Loans. The returned products are its items, so "exchange same product" can give them back, valued at
     * what the customer paid. The debt is OPEN until its settlements add up to the whole amount, then PAID (shown as Closed).
     */
    @Transactional
    public Debt createForCustomerReturn(com.company.erp.returns.customer.CustomerReturn customerReturn, String customerName,
                                        BigDecimal owed, LocalDate expectedDate, List<RefundLine> lines) {
        Debt debt = new Debt();
        debt.setLenderName(customerName);
        debt.setDebtType(DebtType.CUSTOMER_REFUND);
        debt.setDescription("Refund for return of sale " + customerReturn.getSale().getSaleNumber());
        debt.setPrincipalAmount(owed);
        debt.setInterestAmount(BigDecimal.ZERO);
        debt.setTotalAmount(owed);
        debt.setPaidAmount(BigDecimal.ZERO);
        debt.setRemainingAmount(owed);
        debt.setStartDate(LocalDate.now());
        debt.setDueDate(expectedDate);
        debt.setStatus(DebtStatus.OPEN);
        debt.setCustomerReturn(customerReturn);
        debt.setBranch(customerReturn.getBranch());
        debt.setCreatedBy(currentUserEntity());
        for (RefundLine line : lines) {
            DebtItem item = new DebtItem();
            item.setProduct(line.product());
            item.setQuantity(line.quantity());
            item.setUnitCost(line.unitValue());
            debt.addItem(item);
        }
        return debtRepository.save(debt);
    }

    /** One product bought on credit next door (Buy & Sell): what, how many, and at what cost each. */
    public record OutsideCreditLine(Product product, int quantity, BigDecimal unitCost) {
    }

    /**
     * Buy & Sell bought goods on credit: records what is owed to the neighbouring shop in My Credits & Loans, together
     * with the products behind it (so a later settlement can give the same product back).
     */
    @Transactional
    public Debt createForOutsideBuy(String lenderName, String description, BigDecimal owed, LocalDate date,
                                    List<OutsideCreditLine> lines, Branch branch) {
        Debt debt = new Debt();
        debt.setBranch(branch);
        debt.setLenderName(lenderName);
        debt.setDebtType(DebtType.SUPPLIER_CREDIT);
        debt.setDescription(description);
        debt.setPrincipalAmount(owed);
        debt.setInterestAmount(BigDecimal.ZERO);
        debt.setTotalAmount(owed);
        debt.setPaidAmount(BigDecimal.ZERO);
        debt.setRemainingAmount(owed);
        debt.setStartDate(date);
        debt.setStatus(DebtStatus.OPEN);
        debt.setCreatedBy(currentUserEntity());
        for (OutsideCreditLine line : lines) {
            DebtItem item = new DebtItem();
            item.setProduct(line.product());
            item.setQuantity(line.quantity());
            item.setUnitCost(line.unitCost());
            debt.addItem(item);
        }
        return debtRepository.save(debt);
    }

    /** What giving {@code quantity} units of a product would be worth by default (their FIFO cost) and how many we hold. */
    @Transactional(readOnly = true)
    public ExchangeQuoteResponse quoteExchange(UUID debtId, UUID productId, UUID branchId, int quantity) {
        find(debtId);
        branchAccessService.assertCanWriteToBranch(branchId);
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Product", productId));
        int available = 0;
        int counted = 0;
        BigDecimal cost = BigDecimal.ZERO;
        for (ProductBatch b : productBatchRepository.findAvailable(productId, branchId)) {
            available += b.getRemainingQuantity();
            int take = Math.min(b.getRemainingQuantity(), Math.max(quantity, 1) - counted);
            if (take > 0) {
                cost = cost.add(b.getCostPrice().multiply(BigDecimal.valueOf(take)));
                counted += take;
            }
        }
        BigDecimal unitCost = counted == 0 ? BigDecimal.ZERO : cost.divide(BigDecimal.valueOf(counted), 2, RoundingMode.HALF_UP);
        return new ExchangeQuoteResponse(product.getId(), product.getName(), product.getUnit(), available, unitCost);
    }

    /**
     * Settle (part of) a credit by giving the supplier products.
     * <ul>
     *   <li>EXCHANGE_SAME: lines return the credit's own items, valued at what they were bought for; the value can
     *       never exceed what is still owed.</li>
     *   <li>EXCHANGE_DIFFERENT: any other product at an agreed unit value. The value is credited up to what is still
     *       owed; if it is worth more, the supplier pays the difference back (recorded as cash received).</li>
     * </ul>
     * Optional cashPaid settles part of what is still owed after the goods, in the same step. Everything - stock,
     * balance, the history row - succeeds or fails together.
     */
    @Transactional
    public DebtResponse settleByExchange(UUID id, ExchangeSettlementRequest request) {
        Debt debt = find(id);
        requireOpen(debt);
        DebtSettlementType type = request.type();
        if (type == DebtSettlementType.MONEY) {
            throw new BusinessRuleViolationException("Use a repayment to settle with money");
        }
        Branch branch = resolveBranch(debt, request.branchId());
        LocalDate date = request.paymentDate() != null ? request.paymentDate() : LocalDate.now();
        if (date.isAfter(LocalDate.now())) {
            throw new BusinessRuleViolationException("The settlement date cannot be in the future");
        }

        // ---- validate every line and value the goods (nothing is changed yet)
        record Prepared(Product product, DebtItem debtItem, int quantity, BigDecimal unitValue, BigDecimal lineValue) { }
        List<Prepared> lines = new java.util.ArrayList<>();
        Map<UUID, Long> usedOfItem = new HashMap<>();
        BigDecimal goodsValue = BigDecimal.ZERO;
        for (ExchangeSettlementRequest.Line line : request.lines()) {
            Product product = productRepository.findById(line.productId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Product", line.productId()));
            DebtItem item = null;
            BigDecimal unitValue;
            if (type == DebtSettlementType.EXCHANGE_SAME) {
                if (line.debtItemId() == null) {
                    throw new BusinessRuleViolationException("Choose which product of this credit you are giving back");
                }
                item = debt.getItems().stream().filter(i -> i.getId().equals(line.debtItemId())).findFirst()
                        .orElseThrow(() -> new BusinessRuleViolationException("That product is not part of this credit"));
                if (!item.getProduct().getId().equals(product.getId())) {
                    throw new BusinessRuleViolationException("That is not the product this credit was for");
                }
                long left = item.getQuantity() - paymentItemRepository.exchangedQuantity(item.getId())
                        - usedOfItem.getOrDefault(item.getId(), 0L);
                if (line.quantity() > left) {
                    throw new BusinessRuleViolationException("Only " + left + " of " + product.getName()
                            + " can still be given back for this credit");
                }
                usedOfItem.merge(item.getId(), (long) line.quantity(), Long::sum);
                unitValue = item.getUnitCost();   // given back at what it was bought for
            } else {
                if (line.debtItemId() != null) {
                    throw new BusinessRuleViolationException("A different product is not one of this credit's own items");
                }
                if (debt.getItems().stream().anyMatch(i -> i.getProduct().getId().equals(product.getId()))) {
                    throw new BusinessRuleViolationException(product.getName()
                            + " is what this credit was for - use \"Exchange same product\" for it");
                }
                if (line.unitValue() == null) {
                    throw new BusinessRuleViolationException("Enter the value of each " + product.getName());
                }
                unitValue = line.unitValue().setScale(2, RoundingMode.HALF_UP);
            }
            BigDecimal lineValue = unitValue.multiply(BigDecimal.valueOf(line.quantity())).setScale(2, RoundingMode.HALF_UP);
            goodsValue = goodsValue.add(lineValue);
            lines.add(new Prepared(product, item, line.quantity(), unitValue, lineValue));
        }

        BigDecimal remaining = debt.getRemainingAmount();
        if (type == DebtSettlementType.EXCHANGE_SAME && goodsValue.compareTo(remaining) > 0) {
            throw new BusinessRuleViolationException("These goods are worth " + goodsValue.toPlainString()
                    + " but only " + remaining.toPlainString() + " is still owed");
        }
        BigDecimal applied = goodsValue.min(remaining);                 // credited to the debt
        BigDecimal excess = goodsValue.subtract(applied);               // worth more than owed
        // ...and either the other side pays that back in money now, or it stays owed to us as a loan (the default)
        boolean excessInCash = Boolean.TRUE.equals(request.excessPaidInCash());
        BigDecimal cashReceived = excessInCash ? excess : BigDecimal.ZERO;
        BigDecimal excessAsLoan = excessInCash ? BigDecimal.ZERO : excess;
        BigDecimal cashPaid = request.cashPaid() != null ? request.cashPaid().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        if (cashPaid.compareTo(remaining.subtract(applied)) > 0) {
            throw new BusinessRuleViolationException("Only " + remaining.subtract(applied).toPlainString()
                    + " is still owed after these goods, so that much money at most can be paid now");
        }
        BigDecimal credited = applied.add(cashPaid);
        if (credited.signum() <= 0) {
            throw new BusinessRuleViolationException("Enter the products given and their value");
        }

        // ---- record it, then take the goods out of stock
        User user = currentUserEntity();
        DebtPayment payment = new DebtPayment();
        payment.setDebt(debt);
        payment.setSettlementType(type);
        payment.setBranch(branch);
        payment.setPaymentDate(date);
        payment.setAmount(credited);
        payment.setGoodsValue(goodsValue);
        payment.setCashReceived(cashReceived);
        payment.setMethod(cashPaid.signum() > 0 ? (request.method() != null ? request.method() : PaymentMethod.CASH) : null);
        payment.setReference(blankToNull(request.reference()));
        payment.setNote(blankToNull(request.note()));
        payment.setCreatedBy(user);
        paymentRepository.save(payment);

        BigDecimal goodsCost = BigDecimal.ZERO;
        for (Prepared l : lines) {
            boolean toCustomer = debt.getDebtType() == DebtType.CUSTOMER_REFUND;
            List<BatchConsumption> taken = stockMutationService.issueStock(l.product(), branch, l.quantity(),
                    toCustomer ? StockMovementType.CUSTOMER_EXCHANGE : StockMovementType.SUPPLIER_SETTLEMENT,
                    toCustomer ? "Given to " + debt.getLenderName() + " in exchange for returned goods"
                            : "Given to " + debt.getLenderName() + " to settle a credit", user,
                    StockReferenceType.DEBT_SETTLEMENT, payment.getId());
            BigDecimal cost = taken.stream().map(BatchConsumption::lineCost).reduce(BigDecimal.ZERO, BigDecimal::add);
            goodsCost = goodsCost.add(cost);
            DebtPaymentItem item = new DebtPaymentItem();
            item.setDebtItem(l.debtItem());
            item.setProduct(l.product());
            item.setQuantity(l.quantity());
            item.setUnitValue(l.unitValue());
            item.setLineValue(l.lineValue());
            item.setCostTotal(cost);
            payment.addItem(item);
        }
        payment.setGoodsCost(goodsCost);
        paymentRepository.save(payment);
        PaymentMethod moneyMethod = request.method() != null ? request.method() : PaymentMethod.CASH;
        if (cashPaid.signum() > 0) {
            registerMoney(debt, payment, branch, cashPaid, PaymentDirection.OUT, moneyMethod, request.bankId(),
                    request.reference(), date, user);
        }
        if (cashReceived.signum() > 0) {
            registerMoney(debt, payment, branch, cashReceived, PaymentDirection.IN, moneyMethod, request.bankId(),
                    request.reference(), date, user);
        }

        debt.setPaidAmount(debt.getPaidAmount().add(credited));
        refreshBalance(debt);

        if (excessAsLoan.signum() > 0) {
            // The goods were worth more than the credit and the difference was not paid back: the other side owes it to us.
            String party = debt.getLenderName() == null || debt.getLenderName().isBlank() ? "Neighbouring shop" : debt.getLenderName().trim();
            var customer = customerRepository.findFirstByNameIgnoreCaseAndActiveTrue(party).orElseGet(() -> {
                var created = new com.company.erp.customer.Customer();
                created.setName(party);
                return customerRepository.save(created);
            });
            loanService.createFromDebtExcess(customer, branch, excessAsLoan, debt.getId(),
                    "Goods given to settle a credit were worth " + excessAsLoan.toPlainString() + " more than was owed");
        }
        return toDetail(debtRepository.save(debt));
    }

    @Transactional
    public DebtResponse create(DebtRequest request) {
        if (request.debtType() == DebtType.CUSTOMER_REFUND) {
            throw new BusinessRuleViolationException("A customer refund is created by a customer return, not entered by hand");
        }
        validateDates(request);
        Debt debt = new Debt();
        debt.setCreatedBy(currentUserEntity());
        apply(debt, request);
        debt.setPaidAmount(BigDecimal.ZERO);
        debt.setRemainingAmount(debt.getTotalAmount());
        debt.setStatus(DebtStatus.OPEN);
        return toDetail(debtRepository.save(debt));
    }

    /** Edit the details. The total can be changed but never below what has already been repaid. */
    @Transactional
    public DebtResponse update(UUID id, DebtRequest request) {
        validateDates(request);
        Debt debt = find(id);
        if (debt.getStatus() == DebtStatus.CANCELLED) {
            throw new BusinessRuleViolationException("This credit was cancelled and can no longer be edited");
        }
        apply(debt, request);
        if (debt.getTotalAmount().compareTo(debt.getPaidAmount()) < 0) {
            throw new BusinessRuleViolationException("The total to repay cannot be less than the "
                    + debt.getPaidAmount().toPlainString() + " already paid");
        }
        refreshBalance(debt);
        return toDetail(debtRepository.save(debt));
    }

    @Transactional
    public DebtResponse recordPayment(UUID id, DebtPaymentRequest request) {
        Debt debt = find(id);
        requireOpen(debt);
        if (request.amount().compareTo(debt.getRemainingAmount()) > 0) {
            throw new BusinessRuleViolationException("Payment of " + request.amount().toPlainString()
                    + " is more than the " + debt.getRemainingAmount().toPlainString() + " still owed");
        }
        LocalDate date = request.paymentDate() != null ? request.paymentDate() : LocalDate.now();
        if (date.isAfter(LocalDate.now())) {
            throw new BusinessRuleViolationException("The payment date cannot be in the future");
        }

        DebtPayment payment = new DebtPayment();
        User payer = currentUserEntity();
        Branch branch = resolveBranch(debt, request.branchId());
        payment.setDebt(debt);
        payment.setAmount(request.amount());
        payment.setPaymentDate(date);
        payment.setMethod(request.method());
        payment.setBranch(branch);
        payment.setReference(blankToNull(request.reference()));
        payment.setNote(blankToNull(request.note()));
        payment.setCreatedBy(payer);
        paymentRepository.save(payment);
        registerMoney(debt, payment, branch, request.amount(), PaymentDirection.OUT, request.method(), request.bankId(),
                request.reference(), date, payer);

        debt.setPaidAmount(debt.getPaidAmount().add(request.amount()));
        refreshBalance(debt);
        return toDetail(debtRepository.save(debt));
    }

    // ------------------------------------------------------------------ helpers

    /**
     * The branch a settlement is booked at (money paid, goods leaving stock). A supplier credit or a customer refund is
     * bound to the branch it came from, so it is always settled there. A bank loan or any other credit defaults to its
     * own branch but may be paid from another: the branch named, else the credit's, else the user's own.
     */
    private Branch resolveBranch(Debt debt, UUID requested) {
        boolean bound = debt.getBranch() != null
                && (debt.getDebtType() == DebtType.SUPPLIER_CREDIT || debt.getDebtType() == DebtType.CUSTOMER_REFUND);
        UUID id = bound ? debt.getBranch().getId()
                : requested != null ? requested
                : debt.getBranch() != null ? debt.getBranch().getId()
                : branchAccessService.currentUser().getBranchId();
        if (id == null) {
            throw new BusinessRuleViolationException("Choose the branch this money is paid from");
        }
        branchAccessService.assertCanWriteToBranch(id);
        return branchRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Branch", id));
    }

    /**
     * Registers money that moved in a settlement as a payment (the Payments page) and in the financial ledger.
     * OUT = we paid the supplier; IN = the supplier paid us back. The payment points at the credit it belongs to.
     */
    private void registerMoney(Debt debt, DebtPayment settlement, Branch branch, BigDecimal amount, PaymentDirection direction,
                               PaymentMethod method, UUID bankId, String reference, LocalDate date, User user) {
        Payment money = new Payment();
        money.setMethod(method);
        money.setAmount(amount);
        money.setDirection(direction);
        money.setBranch(branch);
        money.setReferenceType(debt.getDebtType() == DebtType.CUSTOMER_REFUND
                ? PaymentReferenceType.CUSTOMER_REFUND : PaymentReferenceType.SUPPLIER_PAYMENT);
        money.setReferenceId(debt.getId());
        bankResolver.attach(money, method, bankId, null, reference);
        money.setReceivedBy(user);
        moneyPaymentRepository.save(money);
        financialTransactionService.record(branch,
                direction == PaymentDirection.OUT ? FinancialTransactionType.PAYMENT_OUT : FinancialTransactionType.PAYMENT_IN,
                amount, date, FinancialReferenceType.DEBT_PAYMENT, settlement.getId());
        if (!date.equals(LocalDate.now())) {
            // A settlement entered for an earlier day shows up on that day in the Payments page.
            entityManager.flush();
            entityManager.createNativeQuery("update payments set created_at = :t, updated_at = :t where id = :id")
                    .setParameter("t", date.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant())
                    .setParameter("id", money.getId()).executeUpdate();
        }
    }

    private static void requireOpen(Debt debt) {
        if (debt.getStatus() == DebtStatus.PAID) {
            throw new BusinessRuleViolationException("This debt is already fully paid");
        }
        if (debt.getStatus() == DebtStatus.CANCELLED) {
            throw new BusinessRuleViolationException("This credit was cancelled - its purchase order was cancelled");
        }
    }

    private void apply(Debt debt, DebtRequest r) {
        BigDecimal interest = r.interestAmount() != null ? r.interestAmount() : BigDecimal.ZERO;
        debt.setLenderName(r.lenderName().trim());
        debt.setDebtType(r.debtType());
        debt.setDescription(blankToNull(r.description()));
        debt.setPrincipalAmount(r.principalAmount());
        debt.setInterestAmount(interest);
        debt.setTotalAmount(r.principalAmount().add(interest));
        debt.setStartDate(r.startDate());
        debt.setDueDate(r.dueDate());
        debt.setNotes(blankToNull(r.notes()));
        // A credit from a purchase or a return keeps the branch it came from; one entered by hand (bank loan, other credit)
        // takes the branch chosen here.
        // Someone who works in a branch always enters it for their own branch; only the Super Admin may leave it
        // without one (a business-wide loan) or choose another branch.
        if (debt.getPurchaseOrder() == null && debt.getCustomerReturn() == null) {
            var caller = branchAccessService.currentUser();
            UUID target = r.branchId() != null ? r.branchId() : (caller.isSuperAdmin() ? null : caller.getBranchId());
            if (target != null) {
                branchAccessService.assertCanWriteToBranch(target);
                UUID branchToSet = target;
                debt.setBranch(branchRepository.findById(branchToSet)
                        .orElseThrow(() -> ResourceNotFoundException.of("Branch", branchToSet)));
            }
        }
    }

    private void refreshBalance(Debt debt) {
        debt.setRemainingAmount(debt.getTotalAmount().subtract(debt.getPaidAmount()));
        if (debt.getRemainingAmount().signum() == 0) {
            debt.setStatus(DebtStatus.PAID);
        } else if (debt.getPaidAmount().signum() > 0) {
            debt.setStatus(DebtStatus.PARTIALLY_PAID);
        } else {
            debt.setStatus(DebtStatus.OPEN);
        }
    }

    private void validateDates(DebtRequest r) {
        if (r.dueDate() != null && r.dueDate().isBefore(r.startDate())) {
            throw new BusinessRuleViolationException("The due date cannot be before the start date");
        }
    }

    /**
     * Which branches' credits the caller may see: null = all of them (the Super Admin on "All branches", which also
     * takes in business-wide loans with no branch); otherwise the branch(es) in scope - for everyone but the Super Admin
     * that is always their own branch, whatever scope was asked for.
     */
    private List<UUID> visibleBranchIds(BranchAccessService.BranchScope scope, UUID branchId) {
        var user = branchAccessService.currentUser();
        BranchAccessService.BranchScope effective = scope != null ? scope : BranchAccessService.BranchScope.ALL;
        if (user.isSuperAdmin() && effective == BranchAccessService.BranchScope.ALL) {
            return null;
        }
        return branchAccessService.resolveReadableBranchIds(effective, branchId);
    }

    /** A credit of another branch - or a business-wide one - does not exist as far as a branch user is concerned. */
    private void assertCanSee(Debt debt) {
        var user = branchAccessService.currentUser();
        if (user.isSuperAdmin()) {
            return;
        }
        if (debt.getBranch() == null || !debt.getBranch().getId().equals(user.getBranchId())) {
            throw ResourceNotFoundException.of("Debt", debt.getId());
        }
    }

    private Debt find(UUID id) {
        Debt debt = debtRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Debt", id));
        assertCanSee(debt);
        return debt;
    }

    private DebtResponse toDetail(Debt debt) {
        List<DebtPaymentResponse> payments = paymentRepository
                .findByDebtIdOrderByPaymentDateDescCreatedAtDesc(debt.getId())
                .stream().map(DebtPaymentResponse::from).toList();
        List<DebtItemResponse> items = debt.getItems().stream()
                .map(i -> DebtItemResponse.from(i, (int) paymentItemRepository.exchangedQuantity(i.getId())))
                .toList();
        return DebtResponse.from(debt, payments, items);
    }

    private User currentUserEntity() {
        return userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
