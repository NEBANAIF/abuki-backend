package com.company.erp.returns.customer;

import com.company.erp.common.dto.PageResponse;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ForbiddenException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.finance.FinancialReferenceType;
import com.company.erp.finance.FinancialTransactionService;
import com.company.erp.finance.FinancialTransactionType;
import com.company.erp.bank.BankResolver;
import com.company.erp.debt.Debt;
import com.company.erp.debt.DebtItem;
import com.company.erp.debt.DebtRepository;
import com.company.erp.debt.DebtService;
import com.company.erp.debt.DebtSettlementType;
import com.company.erp.debt.dto.DebtPaymentRequest;
import com.company.erp.debt.dto.ExchangeSettlementRequest;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.payment.Payment;
import com.company.erp.payment.PaymentDirection;
import com.company.erp.payment.PaymentMethod;
import com.company.erp.payment.PaymentReferenceType;
import com.company.erp.payment.PaymentRepository;
import com.company.erp.product.Product;
import com.company.erp.loan.Loan;
import com.company.erp.loan.LoanRepository;
import com.company.erp.loan.LoanService;
import com.company.erp.returns.ReturnStatus;
import com.company.erp.returns.customer.dto.CreateCustomerReturnRequest;
import com.company.erp.returns.customer.dto.CustomerReturnResponse;
import com.company.erp.returns.customer.dto.CustomerReturnSummaryResponse;
import com.company.erp.sales.Sale;
import com.company.erp.sales.SaleBatchAllocation;
import com.company.erp.sales.SaleRepository;
import com.company.erp.security.BranchAccessService;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Customer returns (spec section 21): Customer -> original Sale ->
 * returned items -> validate -> restock if appropriate -> update
 * batch/inventory -> stock history -> reverse financial impact. The
 * reversal posts its own signed ledger entries (negative SALE_REVENUE,
 * negative COGS for the restocked portion) rather than editing the
 * original sale's entries - see FinancialTransaction's javadoc. Note the
 * P&L itself still nets these out via CustomerReturnItemRepository
 * queries directly against CustomerReturn/CustomerReturnItem, not by
 * summing this ledger.
 * <p>
 * The refund side of the reversal is loan-aware: if the sale was (partly)
 * paid on credit, the refund first writes down the associated Loan (see
 * LoanService.reduceForReturn) rather than treating the whole amount as
 * cash going back out - only whatever exceeds the loan's balance posts as
 * a real PAYMENT_OUT, since that portion is the only part actually
 * collected as cash/bank in the first place.
 * <p>
 * The whole return is one @Transactional method, exactly like POS
 * checkout - there's no PENDING/APPROVED staging (see ReturnStatus).
 * <p>
 * HOW THE CUSTOMER IS MADE WHOLE: money back, the same product again, or a different product. Whatever is not
 * settled at once is registered as an OPEN obligation in My Credits & Loans (type CUSTOMER_REFUND, due on the expected
 * date) - the business owes the customer. Money paid and goods given later are settled there; once the settlements add
 * up to the whole amount the obligation closes. A refund paid in full at once needs no obligation. Money that moves is
 * registered on the Payments page (OUT: refund; IN: a customer paying the difference on a dearer exchange).
 */
@Service
@RequiredArgsConstructor
public class CustomerReturnService {

    private final CustomerReturnRepository customerReturnRepository;
    private final CustomerReturnItemRepository customerReturnItemRepository;
    private final SaleRepository saleRepository;
    private final UserRepository userRepository;
    private final BranchAccessService branchAccessService;
    private final StockMutationService stockMutationService;
    private final FinancialTransactionService financialTransactionService;
    private final LoanRepository loanRepository;
    private final LoanService loanService;
    private final DebtRepository debtRepository;
    private final DebtService debtService;
    private final PaymentRepository paymentRepository;
    private final BankResolver bankResolver;

    @Transactional
    public CustomerReturnResponse create(CreateCustomerReturnRequest request) {
        Sale sale = saleRepository.findById(request.saleId())
                .orElseThrow(() -> ResourceNotFoundException.of("Sale", request.saleId()));
        branchAccessService.assertCanWriteToBranch(sale.getBranch().getId());

        User processor = currentUserEntity();

        CustomerReturn customerReturn = new CustomerReturn();
        customerReturn.setSale(sale);
        customerReturn.setCustomer(sale.getCustomer());
        customerReturn.setBranch(sale.getBranch());
        customerReturn.setStatus(ReturnStatus.COMPLETED);
        customerReturn.setProcessedBy(processor);
        customerReturn.setRefundAmount(BigDecimal.ZERO);
        CustomerReturnSettlementType settlementType = request.settlementType() != null
                ? request.settlementType() : CustomerReturnSettlementType.MONEY_REFUND;
        customerReturn.setSettlementType(settlementType);
        customerReturn.setExpectedDate(request.expectedDate());

        BigDecimal totalRefund = BigDecimal.ZERO;
        BigDecimal totalReversedCogs = BigDecimal.ZERO;
        // what came back, at the price the customer paid - the products of the refund obligation, if one is needed
        Map<String, DebtService.RefundLine> returnedLines = new LinkedHashMap<>();

        for (var itemRequest : request.items()) {
            SaleBatchAllocation allocation = findAllocationOnSale(sale, itemRequest.saleBatchAllocationId());

            int alreadyReturned = customerReturnItemRepository.sumReturnedForAllocation(allocation.getId());
            int stillReturnable = allocation.getQuantityAllocated() - alreadyReturned;
            if (itemRequest.quantity() > stillReturnable) {
                throw new BusinessRuleViolationException(
                        "Cannot return " + itemRequest.quantity() + " units from batch " +
                                allocation.getBatch().getBatchNumber() + " - only " + stillReturnable +
                                " of the original " + allocation.getQuantityAllocated() + " remain returnable");
            }

            // Refund at what the customer actually PAID (the SaleItem's
            // unitPrice), never the allocation's unitCost (what the
            // business paid the supplier) - those are different numbers
            // for a reason: one is revenue, the other is COGS.
            BigDecimal unitPricePaid = allocation.getSaleItem().getUnitPrice();
            BigDecimal lineRefund = unitPricePaid.multiply(BigDecimal.valueOf(itemRequest.quantity()));

            CustomerReturnItem item = new CustomerReturnItem();
            item.setSaleBatchAllocation(allocation);
            item.setQuantityReturned(itemRequest.quantity());
            item.setRestocked(itemRequest.restockOrDefault());
            item.setRefundAmount(lineRefund);
            customerReturn.addItem(item);

            totalRefund = totalRefund.add(lineRefund);
            Product returnedProduct = allocation.getSaleItem().getProduct();
            returnedLines.merge(returnedProduct.getId() + "@" + unitPricePaid.toPlainString(),
                    new DebtService.RefundLine(returnedProduct, itemRequest.quantity(), unitPricePaid),
                    (a, b) -> new DebtService.RefundLine(a.product(), a.quantity() + b.quantity(), a.unitValue()));

            if (item.isRestocked()) {
                stockMutationService.restockToBatch(
                        allocation.getSaleItem().getProduct(), sale.getBranch(),
                        allocation.getBatch().getId(), itemRequest.quantity(),
                        StockMovementType.CUSTOMER_RETURN,
                        "Customer return against sale " + sale.getSaleNumber(),
                        processor, StockReferenceType.CUSTOMER_RETURN, sale.getId());
                // Only the restocked portion reverses COGS - see this
                // class's javadoc and CustomerReturnItemRepository's
                // sumReversedCogsForBranchesInRange for why.
                totalReversedCogs = totalReversedCogs.add(
                        allocation.getUnitCost().multiply(BigDecimal.valueOf(itemRequest.quantity())));
            }
            // restocked == false: written off - no stock movement, refund only.
        }

        customerReturn.setRefundAmount(totalRefund);
        CustomerReturn saved = customerReturnRepository.save(customerReturn);

        // Reverse the financial impact. Revenue is reversed for the full
        // returned amount regardless of how the sale was paid - it was
        // recognized in full at sale time (accrual), so returning goods
        // reverses it in full. What happens on the OTHER side of that
        // entry depends on how the sale was paid: if it was (partly) on
        // credit, the customer's debt shrinks first (a write-down, not a
        // payment - see LoanService.reduceForReturn); only the portion
        // that was actually collected as cash/bank is a real PAYMENT_OUT.
        // Without this split, a return against an unpaid credit sale would
        // both leave the Loan balance untouched (customer still shown as
        // owing for goods they returned) AND post a fictitious cash
        // refund for money that was never collected in the first place.
        BigDecimal loanReduction = BigDecimal.ZERO;
        if (sale.getRemainingAmount() != null && sale.getRemainingAmount().signum() > 0) {
            Loan loan = loanRepository.findBySaleId(sale.getId())
                    .orElseThrow(() -> new BusinessRuleViolationException(
                            "Sale " + sale.getSaleNumber() + " has an outstanding balance but no loan record"));
            loanReduction = loanService.reduceForReturn(loan, totalRefund);
        }
        BigDecimal cashRefund = totalRefund.subtract(loanReduction);

        // How much is refunded in money right now. Everything else (an exchange, a later or partial refund) becomes an
        // OPEN obligation to the customer below. A plain refund paid in full is complete at once and needs none.
        boolean moneyRefund = settlementType == CustomerReturnSettlementType.MONEY_REFUND;
        BigDecimal refundNow = !moneyRefund ? BigDecimal.ZERO
                : request.refundNow() == null ? cashRefund : request.refundNow().min(cashRefund);
        boolean settledAtOnce = moneyRefund && refundNow.compareTo(cashRefund) >= 0;
        PaymentMethod method = request.paymentMethod() != null ? request.paymentMethod() : PaymentMethod.CASH;

        LocalDate today = LocalDate.now();
        if (totalRefund.signum() > 0) {
            financialTransactionService.record(sale.getBranch(), FinancialTransactionType.SALE_REVENUE,
                    totalRefund.negate(), today, FinancialReferenceType.CUSTOMER_RETURN, saved.getId());
        }
        if (settledAtOnce && cashRefund.signum() > 0) {
            financialTransactionService.record(sale.getBranch(), FinancialTransactionType.PAYMENT_OUT,
                    cashRefund, today, FinancialReferenceType.CUSTOMER_RETURN, saved.getId());
            // The money that left is also a payment (OUT) on the Payments page.
            Payment refund = new Payment();
            refund.setMethod(method);
            refund.setAmount(cashRefund);
            refund.setDirection(PaymentDirection.OUT);
            refund.setBranch(sale.getBranch());
            refund.setReferenceType(PaymentReferenceType.CUSTOMER_REFUND);
            refund.setReferenceId(sale.getId());
            bankResolver.attach(refund, method, request.bankId(), null, request.accountReference());
            refund.setReceivedBy(processor);
            paymentRepository.save(refund);
        }
        if (totalReversedCogs.signum() > 0) {
            financialTransactionService.record(sale.getBranch(), FinancialTransactionType.COGS,
                    totalReversedCogs.negate(), today, FinancialReferenceType.CUSTOMER_RETURN, saved.getId());
        }

        Debt obligation = null;
        if (!settledAtOnce && cashRefund.signum() > 0) {
            obligation = debtService.createForCustomerReturn(saved,
                    sale.getCustomer() != null ? sale.getCustomer().getName() : "Walk-in customer",
                    cashRefund, request.expectedDate(), new ArrayList<>(returnedLines.values()));
            settleNow(obligation, request, settlementType, refundNow, method, sale);
            obligation = debtRepository.findById(obligation.getId()).orElse(obligation);
        }

        return CustomerReturnResponse.from(saved, obligation);
    }

    @Transactional(readOnly = true)
    public PageResponse<CustomerReturnSummaryResponse> search(BranchAccessService.BranchScope scope,
                                                                UUID specificBranchId, UUID saleId,
                                                                UUID customerId, java.time.Instant from, java.time.Instant to, String search,
                                                                Pageable pageable) {
        var branchIds = branchAccessService.resolveReadableBranchIds(scope, specificBranchId);
        var found = customerReturnRepository.search(branchIds, saleId, customerId, from, to, search, pageable);
        Map<UUID, Debt> obligations = obligationsOf(found.getContent().stream().map(CustomerReturn::getId).toList());
        return PageResponse.of(found.map(r -> CustomerReturnSummaryResponse.from(r, obligations.get(r.getId()))));
    }

    @Transactional(readOnly = true)
    public CustomerReturnResponse get(UUID id) {
        CustomerReturn customerReturn = customerReturnRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Customer return", id));
        branchAccessService.resolveReadableBranchId(customerReturn.getBranch().getId());
        return CustomerReturnResponse.from(customerReturn, debtRepository.findByCustomerReturnId(id).orElse(null),
                customerReturnItemRepository::sumReturnedForAllocation);
    }

    private Map<UUID, Debt> obligationsOf(List<UUID> returnIds) {
        if (returnIds.isEmpty()) {
            return Map.of();
        }
        return debtRepository.findByCustomerReturnIdIn(returnIds).stream()
                .collect(Collectors.toMap(d -> d.getCustomerReturn().getId(), d -> d));
    }

    /**
     * Settles what can be settled at once against the new obligation, through the same settlement code My Credits &
     * Loans uses (so money lands on the Payments page, goods leave stock first-in-first-out, balances update, and the
     * obligation closes itself when nothing is owed). What is left stays OPEN until settled there.
     */
    private void settleNow(Debt obligation, CreateCustomerReturnRequest request, CustomerReturnSettlementType type,
                           BigDecimal refundNow, PaymentMethod method, Sale sale) {
        LocalDate today = LocalDate.now();
        UUID branchId = sale.getBranch().getId();
        if (type == CustomerReturnSettlementType.MONEY_REFUND) {
            if (refundNow.signum() > 0) {
                debtService.recordPayment(obligation.getId(), new DebtPaymentRequest(refundNow, today, method,
                        request.accountReference(), null, branchId, request.bankId()));
            }
            return;
        }
        List<CreateCustomerReturnRequest.ExchangeLine> given = request.exchangeLines() == null ? List.of() : request.exchangeLines();
        BigDecimal cashPaid = request.refundNow() == null ? BigDecimal.ZERO : request.refundNow();
        if (given.isEmpty() && cashPaid.signum() <= 0) {
            return;   // all of it is settled later
        }
        boolean same = type == CustomerReturnSettlementType.EXCHANGE_SAME;
        List<ExchangeSettlementRequest.Line> lines = new ArrayList<>();
        Map<UUID, Integer> usedOfItem = new java.util.HashMap<>();
        for (CreateCustomerReturnRequest.ExchangeLine g : given) {
            UUID itemId = null;
            if (same) {
                // the returned product's item with room left for these units
                DebtItem item = obligation.getItems().stream()
                        .filter(i -> i.getProduct().getId().equals(g.productId())
                                && i.getQuantity() - usedOfItem.getOrDefault(i.getId(), 0) >= g.quantity())
                        .findFirst()
                        .orElseThrow(() -> new BusinessRuleViolationException(
                                "Only the products that came back can be given again as the same product"));
                itemId = item.getId();
                usedOfItem.merge(item.getId(), g.quantity(), Integer::sum);
            }
            lines.add(new ExchangeSettlementRequest.Line(itemId, g.productId(), g.quantity(), g.unitValue()));
        }
        debtService.settleByExchange(obligation.getId(), new ExchangeSettlementRequest(
                same ? DebtSettlementType.EXCHANGE_SAME : DebtSettlementType.EXCHANGE_DIFFERENT, branchId, today, lines,
                cashPaid.signum() > 0 ? cashPaid : null, method, request.accountReference(), null, request.bankId()));
    }

    private SaleBatchAllocation findAllocationOnSale(Sale sale, UUID allocationId) {
        return sale.getItems().stream()
                .flatMap(item -> item.getAllocations().stream())
                .filter(allocation -> allocation.getId().equals(allocationId))
                .findFirst()
                .orElseThrow(() -> new ForbiddenException(
                        "Allocation " + allocationId + " does not belong to sale " + sale.getSaleNumber()));
    }

    private User currentUserEntity() {
        return userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
    }
}
