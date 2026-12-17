package com.company.erp.loan;

import com.company.erp.bank.BankResolver;
import com.company.erp.batch.ProductBatch;
import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.branch.Branch;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.debt.dto.ExchangeQuoteResponse;
import com.company.erp.finance.FinancialReferenceType;
import com.company.erp.finance.FinancialTransactionService;
import com.company.erp.finance.FinancialTransactionType;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.loan.dto.LoanExchangeRequest;
import com.company.erp.loan.dto.LoanResponse;
import com.company.erp.loan.dto.LoanReturnRequest;
import com.company.erp.loan.dto.RecordLoanPaymentRequest;
import com.company.erp.payment.Payment;
import com.company.erp.payment.PaymentDirection;
import com.company.erp.payment.PaymentMethod;
import com.company.erp.payment.PaymentReferenceType;
import com.company.erp.payment.PaymentRepository;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.productbranch.ProductBranchAvailabilityService;
import com.company.erp.returns.customer.CustomerReturn;
import com.company.erp.returns.customer.CustomerReturnRepository;
import com.company.erp.returns.customer.CustomerReturnService;
import com.company.erp.returns.customer.CustomerReturnSettlementType;
import com.company.erp.returns.customer.dto.CreateCustomerReturnItemRequest;
import com.company.erp.returns.customer.dto.CreateCustomerReturnRequest;
import com.company.erp.returns.customer.dto.CustomerReturnResponse;
import com.company.erp.security.BranchAccessService;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Settles a loan with products instead of (or next to) money. Money stays an ordinary loan payment
 * ({@link LoanService#recordPayment}); this handles the other two ways. Every step is linked to its loan and the loan
 * (and its sale) stays OPEN / PARTIALLY_PAID until the steps add up to everything owed, then it is PAID (shown as Closed).
 * <ul>
 *   <li>RETURN_SAME - the borrower gives back the products it took. This is a customer return of the loan's own sale
 *       lines (so the units go back to the exact batches they came from, revenue and cost of goods are reversed, and the
 *       loan shrinks by their value). If they are worth more than is still owed, the difference is refunded in money.</li>
 *   <li>EXCHANGE_DIFFERENT - the borrower gives other products. They are received into stock as a new batch costing their
 *       agreed value, which is credited to the loan. If they are worth more than is still owed, we pay the difference in
 *       money. The sale's revenue was recognised when the goods went out, so nothing else changes in profit.</li>
 * </ul>
 * POS only creates a loan; all of this happens here, on the Loans page.
 */
@Service
@RequiredArgsConstructor
public class LoanSettlementService {

    private final LoanRepository loanRepository;
    private final LoanSettlementRepository loanSettlementRepository;
    private final LoanService loanService;
    private final CustomerReturnService customerReturnService;
    private final CustomerReturnRepository customerReturnRepository;
    private final BranchAccessService branchAccessService;
    private final UserRepository userRepository;
    private final ProductRepository productRepository;
    private final ProductBatchRepository productBatchRepository;
    private final ProductBranchAvailabilityService productBranchAvailabilityService;
    private final StockMutationService stockMutationService;
    private final PaymentRepository paymentRepository;
    private final BankResolver bankResolver;
    private final FinancialTransactionService financialTransactionService;

    /** The borrower gave back (some of) the products it took. */
    @Transactional
    public LoanResponse settleByReturn(UUID loanId, LoanReturnRequest request) {
        Loan loan = findOpenLoan(loanId);
        User user = currentUser();
        BigDecimal remainingBefore = loan.getRemainingAmount();

        List<CreateCustomerReturnItemRequest> items = request.items().stream()
                .map(i -> new CreateCustomerReturnItemRequest(i.saleBatchAllocationId(), i.quantity(), true)).toList();
        CustomerReturnResponse returned = customerReturnService.create(new CreateCustomerReturnRequest(
                loan.getSale().getId(), items, CustomerReturnSettlementType.MONEY_REFUND, null, null,
                request.paymentMethod(), request.bankId(), request.accountReference(), null));

        // the return shrank the loan by what it covered; anything above that was refunded in money
        BigDecimal credited = remainingBefore.subtract(loan.getRemainingAmount());
        CustomerReturn customerReturn = customerReturnRepository.findById(returned.id()).orElseThrow();

        LoanSettlement settlement = new LoanSettlement();
        settlement.setLoan(loan);
        settlement.setSettlementType(LoanSettlementType.RETURN_SAME);
        settlement.setSettlementDate(LocalDate.now());
        settlement.setAmountCredited(credited);
        settlement.setGoodsValue(returned.refundAmount());
        settlement.setCashPaidOut(returned.refundAmount().subtract(credited));
        settlement.setCustomerReturn(customerReturn);
        settlement.setNote(blankToNull(request.note()));
        settlement.setCreatedBy(user);
        customerReturn.getItems().forEach(ri -> {
            var saleItem = ri.getSaleBatchAllocation().getSaleItem();
            LoanSettlementItem line = new LoanSettlementItem();
            line.setProduct(saleItem.getProduct());
            line.setQuantity(ri.getQuantityReturned());
            line.setUnitValue(saleItem.getUnitPrice());
            line.setLineValue(ri.getRefundAmount());
            settlement.addItem(line);
        });
        loanSettlementRepository.save(settlement);
        return loanService.get(loanId);
    }

    /** The borrower gave other products instead (some or all of what it owes). */
    @Transactional
    public LoanResponse settleByExchange(UUID loanId, LoanExchangeRequest request) {
        Loan loan = findOpenLoan(loanId);
        Branch branch = loan.getBranch();
        User user = currentUser();
        LocalDate today = LocalDate.now();

        Set<UUID> borrowedProducts = loan.getSale().getItems().stream()
                .map(i -> i.getProduct().getId()).collect(Collectors.toSet());
        Set<UUID> allowedHere = productBranchAvailabilityService.allowedProductIds(branch.getId());

        record Prepared(Product product, int quantity, BigDecimal unitValue, BigDecimal lineValue) { }
        List<Prepared> lines = new ArrayList<>();
        BigDecimal goodsValue = BigDecimal.ZERO;
        for (LoanExchangeRequest.Line line : request.lines()) {
            Product product = productRepository.findById(line.productId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Product", line.productId()));
            if (borrowedProducts.contains(product.getId())) {
                throw new BusinessRuleViolationException(product.getName()
                        + " is what was borrowed - use \"Return same product\" for it");
            }
            if (!allowedHere.contains(product.getId())) {
                throw new BusinessRuleViolationException(product.getName() + " is not available at " + branch.getName());
            }
            BigDecimal unitValue = line.unitValue().setScale(2, RoundingMode.HALF_UP);
            BigDecimal lineValue = unitValue.multiply(BigDecimal.valueOf(line.quantity())).setScale(2, RoundingMode.HALF_UP);
            goodsValue = goodsValue.add(lineValue);
            lines.add(new Prepared(product, line.quantity(), unitValue, lineValue));
        }

        BigDecimal remaining = loan.getRemainingAmount();
        BigDecimal credited = goodsValue.min(remaining);
        BigDecimal paidOut = goodsValue.subtract(credited);   // worth more than is owed: we pay the borrower the difference
        BigDecimal cashIn = request.cashReceived() == null ? BigDecimal.ZERO
                : request.cashReceived().setScale(2, RoundingMode.HALF_UP);
        if (cashIn.compareTo(remaining.subtract(credited)) > 0) {
            throw new BusinessRuleViolationException("Only " + remaining.subtract(credited).toPlainString()
                    + " is still owed after these goods, so that much money at most can be received now");
        }
        if (goodsValue.signum() <= 0 && cashIn.signum() <= 0) {
            throw new BusinessRuleViolationException("Enter the products received and their value");
        }
        PaymentMethod method = request.method() != null ? request.method() : PaymentMethod.CASH;

        LoanSettlement settlement = new LoanSettlement();
        settlement.setLoan(loan);
        settlement.setSettlementType(LoanSettlementType.EXCHANGE_DIFFERENT);
        settlement.setSettlementDate(today);
        settlement.setAmountCredited(credited);
        settlement.setGoodsValue(goodsValue);
        settlement.setCashPaidOut(paidOut);
        settlement.setNote(blankToNull(request.note()));
        settlement.setCreatedBy(user);
        loanSettlementRepository.save(settlement);

        for (Prepared l : lines) {
            // received at what it was agreed to be worth, so receiving it makes neither profit nor loss
            stockMutationService.receiveStock(l.product(), branch, l.quantity(), l.unitValue(), today,
                    StockMovementType.LOAN_SETTLEMENT_IN,
                    "Received from " + loan.getCustomer().getName() + " to settle a loan", user,
                    StockReferenceType.LOAN_SETTLEMENT, settlement.getId());
            LoanSettlementItem item = new LoanSettlementItem();
            item.setProduct(l.product());
            item.setQuantity(l.quantity());
            item.setUnitValue(l.unitValue());
            item.setLineValue(l.lineValue());
            settlement.addItem(item);
        }
        loanSettlementRepository.save(settlement);

        loanService.applyGoodsSettlement(loan, credited);

        if (paidOut.signum() > 0) {
            Payment out = new Payment();
            out.setMethod(method);
            out.setAmount(paidOut);
            out.setDirection(PaymentDirection.OUT);
            out.setBranch(branch);
            out.setReferenceType(PaymentReferenceType.LOAN_PAYMENT);
            out.setReferenceId(loan.getId());
            bankResolver.attach(out, method, request.bankId(), null, request.accountReference());
            out.setReceivedBy(user);
            paymentRepository.save(out);
            financialTransactionService.record(branch, FinancialTransactionType.PAYMENT_OUT, paidOut, today,
                    FinancialReferenceType.LOAN_SETTLEMENT, settlement.getId());
        }
        if (cashIn.signum() > 0) {
            loanService.recordPayment(loanId, new RecordLoanPaymentRequest(method, cashIn, null,
                    request.accountReference(), request.bankId()));
        }
        return loanService.get(loanId);
    }

    /** What receiving a product would be worth by default (what it last cost here) and how many are in stock. */
    @Transactional(readOnly = true)
    public ExchangeQuoteResponse quote(UUID loanId, UUID productId) {
        Loan loan = loanRepository.findById(loanId).orElseThrow(() -> ResourceNotFoundException.of("Loan", loanId));
        branchAccessService.resolveReadableBranchId(loan.getBranch().getId());
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> ResourceNotFoundException.of("Product", productId));
        int available = productBatchRepository.findAvailable(productId, loan.getBranch().getId()).stream()
                .mapToInt(ProductBatch::getRemainingQuantity).sum();
        BigDecimal lastCost = productBatchRepository
                .findFirstByProductIdAndBranchIdOrderByReceivedDateDescCreatedAtDesc(productId, loan.getBranch().getId())
                .map(ProductBatch::getCostPrice).orElse(BigDecimal.ZERO);
        return new ExchangeQuoteResponse(product.getId(), product.getName(), product.getUnit(), available, lastCost);
    }

    private Loan findOpenLoan(UUID loanId) {
        Loan loan = loanRepository.findById(loanId).orElseThrow(() -> ResourceNotFoundException.of("Loan", loanId));
        branchAccessService.assertCanWriteToBranch(loan.getBranch().getId());
        if (loan.getStatus() == LoanStatus.PAID) {
            throw new BusinessRuleViolationException("This loan is already fully settled");
        }
        if (loan.getSale() == null) {
            throw new BusinessRuleViolationException(
                    "This loan came from settling a credit, not from a sale - collect it with a payment");
        }
        return loan;
    }

    private User currentUser() {
        return userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
