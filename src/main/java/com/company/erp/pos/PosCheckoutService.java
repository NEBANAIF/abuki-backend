package com.company.erp.pos;

import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.bank.BankResolver;
import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ForbiddenException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.customer.Customer;
import com.company.erp.customer.CustomerRepository;
import com.company.erp.expense.ExpenseService;
import com.company.erp.finance.FinancialReferenceType;
import com.company.erp.finance.FinancialTransactionService;
import com.company.erp.finance.FinancialTransactionType;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.loan.LoanService;
import com.company.erp.notification.NotificationService;
import com.company.erp.notification.NotificationType;
import com.company.erp.payment.Payment;
import com.company.erp.payment.PaymentMethod;
import com.company.erp.payment.PaymentRepository;
import com.company.erp.payment.PaymentReferenceType;
import com.company.erp.pos.dto.CheckoutExpenseRequest;
import com.company.erp.pos.dto.CheckoutItemRequest;
import com.company.erp.pos.dto.CheckoutRequest;
import com.company.erp.pos.dto.OutsideBuyRequest;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.sales.DateApproval;
import com.company.erp.sales.PaymentStatus;
import com.company.erp.sales.Sale;
import com.company.erp.sales.SaleBatchAllocation;
import com.company.erp.sales.SaleItem;
import com.company.erp.sales.SaleRepository;
import com.company.erp.sales.dto.SaleResponse;
import com.company.erp.security.BranchAccessService;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.user.Permission;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The single implementation of POS checkout (spec section 11). Every step
 * listed in the spec happens here, in this order, inside one
 * Transactional boundary:
 *
 * 1. Validate branch access        -> branchAccessService.assertCanWriteToBranch
 * 6/7. Create sale (placeholder totals) and persist it -> so it has a
 *      real id before stock moves, so those movements can reference it
 * 2/3/4/5. Validate stock & allocate, update inventory -> stockMutationService.issueStock
 *      (FIFO; throws InsufficientStockException, which rolls back everything)
 * 8. Create batch allocations       -> from the BatchConsumption list issueStock returns
 * 9. Create payment                 -> only if amountPaid greater than 0
 * 10. Create loan if necessary       -> loanService.createFromSale, only when
 *     remainingAmount greater than 0 (customer presence already enforced
 *     below before this point is ever reached).
 * 11. Create stock history           -> done inside issueStock
 * 11b. Sale expenses (optional) -> one Expense row per cost entered at checkout, linked to the sale
 * 12. Create financial transaction   -> financialTransactionService.record,
 *     once for SALE_REVENUE (the final discounted total), once for COGS
 *     (summed from every allocation across every item - never the selling
 *     price), and once for PAYMENT_IN when amountPaid is greater than
 *     zero. These are ledger entries only (see FinancialTransaction's
 *     javadoc) - the P&L itself is still computed straight from
 *     Sale/SaleBatchAllocation, not from these rows.
 *
 * If any step fails - insufficient stock on item 3 of 5, say - the whole
 * transaction rolls back: no sale, no items, no stock movement, no
 * payment, no loan survives. Nothing partial is ever left behind.
 */
@Service
@RequiredArgsConstructor
public class PosCheckoutService {

    private final BranchAccessService branchAccessService;
    private final BranchRepository branchRepository;
    private final ProductRepository productRepository;
    private final CustomerRepository customerRepository;
    private final UserRepository userRepository;
    private final StockMutationService stockMutationService;
    private final SaleRepository saleRepository;
    private final PaymentRepository paymentRepository;
    private final ProductBatchRepository productBatchRepository;
    private final LoanService loanService;
    private final FinancialTransactionService financialTransactionService;
    private final BankResolver bankResolver;
    private final NotificationService notificationService;
    private final ExpenseService expenseService;
    private final OutsideItemService outsideItemService;
    private final com.company.erp.debt.DebtService debtService;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * How one checkout is stamped. A live POS sale is "today, announced to the bell, numbered automatically".
     * An imported sale carries its own invoice number and its real (past) date, and is not announced
     * one notification per row.
     */
    public record SaleContext(String saleNumber, LocalDate date, boolean announce, StockSource stockSource,
                              boolean pastDated) {
        public SaleContext(String saleNumber, LocalDate date, boolean announce, StockSource stockSource) {
            this(saleNumber, date, announce, stockSource, false);
        }

        public static SaleContext live() {
            return new SaleContext(null, LocalDate.now(), true, null);
        }

        public static SaleContext imported(String saleNumber, LocalDate date) {
            return new SaleContext(saleNumber, date, false, null);
        }

        /** A sale made from stock that already left the warehouse (see warehouse.WarehouseSettlementService). */
        public static SaleContext fromIssuedStock(LocalDate date, StockSource source) {
            return new SaleContext(null, date, true, source);
        }
    }

    /**
     * Where a sale line's stock comes from when it must NOT be taken out of the shelves again: the units were already
     * taken out when the warehouse gave them out, so the sale just claims them (and their real batch costs).
     */
    @FunctionalInterface
    public interface StockSource {
        List<com.company.erp.batch.BatchConsumption> take(Product product, int quantity);
    }

    /**
     * A live POS checkout. The cashier may give the day the sale really happened (a sale entered later);
     * without one it is today's. A date in the future is refused.
     */
    @Transactional
    public SaleResponse checkout(CheckoutRequest request) {
        LocalDate today = LocalDate.now();
        LocalDate day = request.saleDate() != null ? request.saleDate() : today;
        if (day.isAfter(today)) {
            throw new BusinessRuleViolationException("The sale date cannot be in the future");
        }
        boolean past = day.isBefore(today);
        if (past) {
            var caller = branchAccessService.currentUser();
            if (!caller.hasPermission(Permission.SALE_BACKDATE) && !caller.hasPermission(Permission.SALE_DATE_APPROVE)) {
                throw new ForbiddenException("Your role is not allowed to enter a sale with a past date");
            }
        }
        return checkout(request, new SaleContext(null, day, true, null, past));
    }

    @Transactional
    public SaleResponse checkout(CheckoutRequest request, SaleContext context) {
        branchAccessService.assertCanWriteToBranch(request.branchId());

        // What this caller's role may do on the sale itself (set on the Roles page).
        var caller = branchAccessService.currentUser();
        if (request.discountAmount() != null && request.discountAmount().signum() > 0
                && !caller.hasPermission(Permission.POS_DISCOUNT)) {
            throw new ForbiddenException("Your role is not allowed to give a discount");
        }
        for (CheckoutItemRequest item : request.items()) {
            if (item.batchId() != null && !caller.hasPermission(Permission.POS_CHOOSE_BATCH)) {
                throw new ForbiddenException("Your role is not allowed to choose the batch to sell from");
            }
        }

        boolean hasExpenses = request.expenses() != null && !request.expenses().isEmpty();
        if (hasExpenses && !caller.hasPermission(Permission.EXPENSE_CREATE)) {
            throw new ForbiddenException("Your role is not allowed to log expenses");
        }

        Branch branch = branchRepository.findById(request.branchId())
                .orElseThrow(() -> ResourceNotFoundException.of("Branch", request.branchId()));
        User cashier = userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();

        Customer customer = null;
        if (request.customerId() != null) {
            customer = customerRepository.findById(request.customerId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Customer", request.customerId()));
        }

        Sale sale = new Sale();
        sale.setSaleNumber(context.saleNumber() != null ? context.saleNumber() : generateSaleNumber());
        sale.setBranch(branch);
        sale.setCustomer(customer);
        sale.setCreatedBy(cashier);
        sale.setRecordedAt(Instant.now());
        if (context.pastDated()) {
            // someone who may approve past dates approves their own; everyone else waits for an admin
            sale.setDateApproval(caller.hasPermission(Permission.SALE_DATE_APPROVE) ? DateApproval.APPROVED : DateApproval.PENDING);
        }
        sale.setRemark(request.remark() == null || request.remark().isBlank() ? null : request.remark().trim());
        sale.setTotalAmount(BigDecimal.ZERO);
        sale.setDiscountAmount(BigDecimal.ZERO);
        sale.setPaidAmount(BigDecimal.ZERO);
        sale.setRemainingAmount(BigDecimal.ZERO);
        sale.setPaymentStatus(PaymentStatus.CREDIT);
        sale = saleRepository.save(sale);

        BigDecimal subtotal = BigDecimal.ZERO;
        BigDecimal totalCogs = BigDecimal.ZERO;
        // What is still owed to the shops the cashier bought from just now (seller name -> amount).
        // What is still owed per neighbouring shop, with the products it is for (so a settlement can give them back).
        record OwedToSeller(BigDecimal amount, java.util.List<com.company.erp.debt.DebtService.OutsideCreditLine> lines) { }
        java.util.Map<String, OwedToSeller> owedToSellers = new java.util.LinkedHashMap<>();

        for (CheckoutItemRequest itemRequest : request.items()) {
            Product product = resolveProduct(itemRequest);

            // Products have no stored price - the cashier sets it on every line.
            BigDecimal unitPrice = itemRequest.unitPrice();
            if (unitPrice == null) {
                throw new BusinessRuleViolationException(
                        "Enter a selling price for '" + product.getName() + "'");
            }
            BigDecimal lineTotal = unitPrice.multiply(BigDecimal.valueOf(itemRequest.quantity()));
            subtotal = subtotal.add(lineTotal);

            // BUY & SELL: part (or all) of this line was bought next door just now. Receive it into stock at what it cost,
            // then sell it below like any other stock - so cost of goods, profit, reports and stock history stay right.
            int boughtOutside = 0;
            String sellerName = null;
            if (itemRequest.outside() != null) {
                OutsideBuyRequest outside = itemRequest.outside();
                boughtOutside = outsideQuantity(itemRequest);
                sellerName = outside.sellerName() == null || outside.sellerName().isBlank() ? null : outside.sellerName().trim();
                stockMutationService.receiveStock(product, branch, boughtOutside, outside.unitCost(), context.date(),
                        StockMovementType.BATCH_ADDED,
                        "Bought outside" + (sellerName != null ? " from " + sellerName : "") + " for sale " + sale.getSaleNumber(),
                        cashier, StockReferenceType.SALE, sale.getId());
                BigDecimal cost = outside.unitCost().multiply(BigDecimal.valueOf(boughtOutside));
                BigDecimal owedHere = outside.amountPaid() != null ? cost.subtract(outside.amountPaid()) : BigDecimal.ZERO;
                // What is paid to the other shop right now is money out: register it on the Payments page and the ledger.
                BigDecimal paidHere = cost.subtract(owedHere);
                if (paidHere.signum() > 0) {
                    Payment supplierPayment = new Payment();
                    PaymentMethod supplierMethod = outside.paymentMethod() != null ? outside.paymentMethod() : PaymentMethod.CASH;
                    supplierPayment.setMethod(supplierMethod);
                    supplierPayment.setAmount(paidHere);
                    supplierPayment.setDirection(com.company.erp.payment.PaymentDirection.OUT);
                    supplierPayment.setBranch(branch);
                    supplierPayment.setReferenceType(PaymentReferenceType.SUPPLIER_PAYMENT);
                    supplierPayment.setReferenceId(sale.getId());
                    bankResolver.attach(supplierPayment, supplierMethod, outside.bankId(), null, outside.accountReference());
                    supplierPayment.setReceivedBy(cashier);
                    paymentRepository.save(supplierPayment);
                    financialTransactionService.record(branch, FinancialTransactionType.PAYMENT_OUT, paidHere,
                            context.date(), FinancialReferenceType.SALE, sale.getId());
                }
                if (owedHere.signum() > 0) {
                    OwedToSeller owedSoFar = owedToSellers.computeIfAbsent(sellerName != null ? sellerName : "",
                            k -> new OwedToSeller(BigDecimal.ZERO, new java.util.ArrayList<>()));
                    owedSoFar.lines().add(new com.company.erp.debt.DebtService.OutsideCreditLine(
                            product, boughtOutside, outside.unitCost()));
                    owedToSellers.put(sellerName != null ? sellerName : "",
                            new OwedToSeller(owedSoFar.amount().add(owedHere), owedSoFar.lines()));
                }
            }

            // Optional: the cashier can pick the specific batch being sold. Otherwise FIFO.
            var consumptions = context.stockSource() != null
                    ? context.stockSource().take(product, itemRequest.quantity())
                    : itemRequest.batchId() != null
                    ? stockMutationService.issueFromBatch(
                            product, branch, itemRequest.batchId(), itemRequest.quantity(), StockMovementType.SALE,
                            "POS sale " + sale.getSaleNumber(), cashier, StockReferenceType.SALE, sale.getId())
                    : stockMutationService.issueStock(
                            product, branch, itemRequest.quantity(), StockMovementType.SALE,
                            "POS sale " + sale.getSaleNumber(), cashier, StockReferenceType.SALE, sale.getId());

            SaleItem saleItem = new SaleItem();
            saleItem.setProduct(product);
            saleItem.setQuantity(itemRequest.quantity());
            saleItem.setUnitPrice(unitPrice);
            saleItem.setLineTotal(lineTotal);
            // the note on the sale line counts the sold units that came from next door; any extra bought stays in stock
            saleItem.setOutsideQuantity(Math.min(boughtOutside, itemRequest.quantity()));
            saleItem.setOutsideSeller(sellerName);
            sale.addItem(saleItem);

            for (var consumption : consumptions) {
                SaleBatchAllocation allocation = new SaleBatchAllocation();
                allocation.setBatch(productBatchRepository.getReferenceById(consumption.batchId()));
                allocation.setQuantityAllocated(consumption.quantityConsumed());
                allocation.setUnitCost(consumption.unitCost());
                saleItem.addAllocation(allocation);
                totalCogs = totalCogs.add(
                        consumption.unitCost().multiply(BigDecimal.valueOf(consumption.quantityConsumed())));
            }
        }

        // Money still owed for goods bought next door becomes a supplier credit under My Credits & Loans.
        for (var owed : owedToSellers.entrySet()) {
            debtService.createForOutsideBuy(
                    owed.getKey().isEmpty() ? "Neighbouring shop" : owed.getKey(),
                    "Bought outside for sale " + sale.getSaleNumber(),
                    owed.getValue().amount(), context.date(), owed.getValue().lines(), branch);
        }

        BigDecimal discount = request.discountAmount() != null ? request.discountAmount() : BigDecimal.ZERO;
        if (discount.compareTo(subtotal) > 0) {
            throw new BusinessRuleViolationException("Discount cannot exceed the sale subtotal");
        }
        BigDecimal total = subtotal.subtract(discount);

        if (request.amountPaid().compareTo(total) > 0) {
            throw new BusinessRuleViolationException("Amount paid cannot exceed the sale total");
        }
        BigDecimal remaining = total.subtract(request.amountPaid());
        if (request.isGiveOnCredit()) {
            // Products leave on credit to a neighbouring store: nothing is paid now, the store and the expected
            // repayment date are known, and everything else is settled later on the Loans page.
            if (customer == null) {
                throw new BusinessRuleViolationException("Choose the store that is taking the products");
            }
            if (request.amountPaid().signum() > 0) {
                throw new BusinessRuleViolationException("Giving on credit takes no payment - settle it later on the Loans page");
            }
            if (request.loanDueDate() == null) {
                throw new BusinessRuleViolationException("Enter the date the store is expected to repay");
            }
            if (request.loanDueDate().isBefore(LocalDate.now())) {
                throw new BusinessRuleViolationException("The expected repayment date cannot be in the past");
            }
            if (request.items().stream().anyMatch(i -> i.outside() != null)) {
                throw new BusinessRuleViolationException("Products bought next door cannot be given on credit in the same step");
            }
        }
        if (remaining.compareTo(BigDecimal.ZERO) > 0 && customer == null) {
            throw new BusinessRuleViolationException(
                    "A customer is required whenever a sale is not paid in full (credit/partial balance)");
        }

        sale.setTotalAmount(total);
        sale.setDiscountAmount(discount);
        sale.setPaidAmount(request.amountPaid());
        sale.setRemainingAmount(remaining);
        sale.setPaymentStatus(derivePaymentStatus(request.amountPaid(), total));

        if (request.amountPaid().compareTo(BigDecimal.ZERO) > 0) {
            Payment payment = new Payment();
            payment.setMethod(request.paymentMethod());
            payment.setAmount(request.amountPaid());
            payment.setBranch(branch);
            payment.setReferenceType(PaymentReferenceType.SALE);
            payment.setReferenceId(sale.getId());
            // Links the chosen registered bank (or refuses a BANK payment with no bank at all).
            bankResolver.attach(payment, request.paymentMethod(), request.bankId(),
                    request.bankName(), request.accountReference());
            payment.setReceivedBy(cashier);
            paymentRepository.save(payment);
        }

        if (remaining.compareTo(BigDecimal.ZERO) > 0) {
            // customer == null was already rejected above whenever
            // remaining > 0, so this is always safe to call.
            loanService.createFromSale(sale, request.loanDueDate(),
                    request.isGiveOnCredit() ? com.company.erp.loan.LoanKind.STORE_CREDIT : com.company.erp.loan.LoanKind.CREDIT_SALE);
        }

        LocalDate today = context.date();
        financialTransactionService.record(branch, FinancialTransactionType.SALE_REVENUE, total, today,
                FinancialReferenceType.SALE, sale.getId());
        financialTransactionService.record(branch, FinancialTransactionType.COGS, totalCogs, today,
                FinancialReferenceType.SALE, sale.getId());
        if (request.amountPaid().compareTo(BigDecimal.ZERO) > 0) {
            financialTransactionService.record(branch, FinancialTransactionType.PAYMENT_IN, request.amountPaid(),
                    today, FinancialReferenceType.SALE, sale.getId());
        }

        if (hasExpenses) {
            for (CheckoutExpenseRequest e : request.expenses()) {
                expenseService.createForSale(branch, sale, cashier, e.category(), e.amount(), e.description().trim(),
                        e.paymentMethod() != null ? e.paymentMethod() : PaymentMethod.CASH, context.date());
            }
        }

        if (!today.equals(LocalDate.now())) {
            backdate(sale, today);
        }
        if (!context.announce()) {
            return SaleResponse.from(sale);
        }

        if (sale.getDateApproval() == DateApproval.PENDING) {
            // told to whoever reviews: this sale is dated in the past and needs approving (a normal sale notice would be
            // born approved and nobody would look at it)
            notificationService.record(NotificationType.SALE_BACKDATED, "Past-dated sale needs approval",
                    sale.getSaleNumber() + " · dated " + today + " · entered today by " + cashier.getName()
                            + " · total " + total.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                            + " at " + branch.getName(),
                    branch, cashier, "SALE", sale.getId());
            return SaleResponse.from(sale);
        }

        notificationService.record(NotificationType.SALE_COMPLETED, "New sale",
                sale.getSaleNumber() + " · " + request.items().size()
                        + (request.items().size() == 1 ? " item" : " items")
                        + " · total " + total.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                        + " · " + sale.getPaymentStatus().name().toLowerCase() + " at " + branch.getName(),
                branch, cashier, "SALE", sale.getId());

        return SaleResponse.from(sale);
    }

    /**
     * A sale entered later than it happened (an import) must show up on its real day in sales history,
     * reports, the payment list, the loan and stock history. createdAt is write-once in JPA, so the dates
     * are set with direct updates after the rows exist.
     */
    private void backdate(Sale sale, LocalDate day) {
        Instant at = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant();
        entityManager.flush();
        entityManager.createNativeQuery("update sales set created_at = :t, updated_at = :t where id = :id")
                .setParameter("t", at).setParameter("id", sale.getId()).executeUpdate();
        entityManager.createNativeQuery(
                        "update payments set created_at = :t, updated_at = :t where reference_type = 'SALE' and reference_id = :id")
                .setParameter("t", at).setParameter("id", sale.getId()).executeUpdate();
        entityManager.createNativeQuery("update loans set created_at = :t, updated_at = :t where sale_id = :id")
                .setParameter("t", at).setParameter("id", sale.getId()).executeUpdate();
        entityManager.createNativeQuery(
                        "update stock_history set occurred_at = :t where reference_type = 'SALE' and reference_id = :id")
                .setParameter("t", at).setParameter("id", sale.getId()).executeUpdate();
    }

    /** The registered product of a line, or - for an item bought next door that is not registered - its hidden stand-in. */
    private Product resolveProduct(CheckoutItemRequest item) {
        if (item.productId() != null) {
            return productRepository.findById(item.productId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Product", item.productId()));
        }
        if (item.outside() == null) {
            throw new BusinessRuleViolationException("Choose a product");
        }
        return outsideItemService.findOrCreate(item.outside().name());
    }

    /**
     * Validates an outside purchase and returns how many units were bought outside. That may be MORE than the line sells
     * (bought 10, sold 7): the extra units go into stock at what they cost and can be sold later; all of them are paid for
     * (or owed) to the other shop.
     */
    private int outsideQuantity(CheckoutItemRequest item) {
        OutsideBuyRequest outside = item.outside();
        if (outside.unitCost() == null) {
            throw new BusinessRuleViolationException("Enter what you paid for each unit");
        }
        int bought = outside.quantity() == null ? item.quantity() : outside.quantity();
        if (bought < 1) {
            throw new BusinessRuleViolationException("Enter how many units were bought next door");
        }
        BigDecimal cost = outside.unitCost().multiply(BigDecimal.valueOf(bought));
        if (outside.amountPaid() != null && outside.amountPaid().compareTo(cost) > 0) {
            throw new BusinessRuleViolationException("The amount paid to the seller cannot be more than the cost");
        }
        return bought;
    }

    private PaymentStatus derivePaymentStatus(BigDecimal amountPaid, BigDecimal total) {
        if (amountPaid.compareTo(total) >= 0) {
            return PaymentStatus.PAID;
        }
        if (amountPaid.compareTo(BigDecimal.ZERO) > 0) {
            return PaymentStatus.PARTIAL;
        }
        return PaymentStatus.CREDIT;
    }

    private String generateSaleNumber() {
        String stamp = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String candidate;
        do {
            int suffix = ThreadLocalRandom.current().nextInt(10000, 99999);
            candidate = "SALE-" + stamp + "-" + suffix;
        } while (saleRepository.existsBySaleNumber(candidate));
        return candidate;
    }
}
