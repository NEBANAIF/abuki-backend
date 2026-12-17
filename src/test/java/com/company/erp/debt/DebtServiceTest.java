package com.company.erp.debt;

import com.company.erp.batch.BatchConsumption;
import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.debt.dto.DebtResponse;
import com.company.erp.debt.dto.ExchangeSettlementRequest;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.security.BranchAccessService;
import com.company.erp.security.UserPrincipal;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.user.Role;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Settling a supplier credit with money or with products: balances, stock, links and the gain / loss. */
@ExtendWith(MockitoExtension.class)
class DebtServiceTest {

    @Mock private DebtRepository debtRepository;
    @Mock private DebtPaymentRepository paymentRepository;
    @Mock private BranchAccessService branchAccessService;
    @Mock private UserRepository userRepository;
    @Mock private ProductRepository productRepository;
    @Mock private BranchRepository branchRepository;
    @Mock private ProductBatchRepository productBatchRepository;
    @Mock private StockMutationService stockMutationService;
    @Mock private DebtPaymentItemRepository paymentItemRepository;
    @Mock private com.company.erp.payment.PaymentRepository moneyPaymentRepository;
    @Mock private com.company.erp.bank.BankResolver bankResolver;
    @Mock private com.company.erp.finance.FinancialTransactionService financialTransactionService;
    @Mock private com.company.erp.loan.LoanService loanService;
    @Mock private com.company.erp.customer.CustomerRepository customerRepository;

    private DebtService service;
    private User user;
    private Branch branch;
    private Product camera;   // what the credit was for
    private Product lens;     // something else we hold
    private Debt debt;
    private DebtItem item;

    @BeforeEach
    void setUp() {
        service = new DebtService(debtRepository, paymentRepository, branchAccessService, userRepository,
                productRepository, branchRepository, productBatchRepository, stockMutationService, paymentItemRepository,
                moneyPaymentRepository, bankResolver, financialTransactionService, loanService, customerRepository);
        user = new User();
        user.setName("Cashier");
        user.setRole(Role.SUPER_ADMIN);
        user.setId(UUID.randomUUID());
        branch = new Branch();
        branch.setName("Shop");
        branch.setId(UUID.randomUUID());
        camera = product("Camera");
        lens = product("Lens");

        debt = new Debt();
        debt.setId(UUID.randomUUID());
        debt.setLenderName("Next-door shop");
        debt.setDebtType(DebtType.SUPPLIER_CREDIT);
        debt.setPrincipalAmount(new BigDecimal("1000"));
        debt.setInterestAmount(BigDecimal.ZERO);
        debt.setTotalAmount(new BigDecimal("1000"));
        debt.setPaidAmount(BigDecimal.ZERO);
        debt.setRemainingAmount(new BigDecimal("1000"));
        debt.setStartDate(LocalDate.now());
        debt.setStatus(DebtStatus.OPEN);
        debt.setCreatedBy(user);
        item = new DebtItem();
        item.setId(UUID.randomUUID());
        item.setProduct(camera);
        item.setQuantity(5);
        item.setUnitCost(new BigDecimal("200"));
        debt.addItem(item);

        lenient().when(debtRepository.findById(debt.getId())).thenReturn(Optional.of(debt));
        lenient().when(debtRepository.save(any(Debt.class))).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(branchAccessService.currentUser()).thenReturn(new UserPrincipal(user));
        lenient().when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        lenient().when(branchRepository.findById(branch.getId())).thenReturn(Optional.of(branch));
        lenient().when(productRepository.findById(camera.getId())).thenReturn(Optional.of(camera));
        lenient().when(productRepository.findById(lens.getId())).thenReturn(Optional.of(lens));
        lenient().when(paymentItemRepository.exchangedQuantity(any())).thenReturn(0L);
        lenient().when(paymentRepository.save(any(DebtPayment.class))).thenAnswer(inv -> {
            DebtPayment p = inv.getArgument(0);
            if (p.getId() == null) {
                p.setId(UUID.randomUUID());
                p.setCreatedAt(Instant.now());
            }
            return p;
        });
        lenient().when(paymentRepository.findByDebtIdOrderByPaymentDateDescCreatedAtDesc(any())).thenReturn(List.of());
    }

    private Product product(String name) {
        Product p = new Product();
        p.setName(name);
        p.setUnit("pcs");
        p.setId(UUID.randomUUID());
        return p;
    }

    /** Stock leaves the shelf at this unit cost (FIFO). */
    private void stockCosts(Product p, int quantity, String unitCost) {
        when(stockMutationService.issueStock(eq(p), eq(branch), eq(quantity), eq(StockMovementType.SUPPLIER_SETTLEMENT),
                any(), eq(user), eq(StockReferenceType.DEBT_SETTLEMENT), any()))
                .thenReturn(List.of(new BatchConsumption(UUID.randomUUID(), "B1", quantity, new BigDecimal(unitCost))));
    }

    private ExchangeSettlementRequest request(DebtSettlementType type, BigDecimal cashPaid, ExchangeSettlementRequest.Line... lines) {
        return new ExchangeSettlementRequest(type, branch.getId(), null, List.of(lines), cashPaid, null, null, null, null);
    }

    // ------------------------------------------------------------------ same product

    @Test
    void givingTheSameProductBackIsValuedAtWhatItWasBoughtForAndLowersWhatIsOwed() {
        stockCosts(camera, 2, "200");

        DebtResponse r = service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_SAME, null,
                new ExchangeSettlementRequest.Line(item.getId(), camera.getId(), 2, new BigDecimal("999"))));   // the sent value is ignored

        assertThat(r.paidAmount()).isEqualByComparingTo("400");
        assertThat(r.remainingAmount()).isEqualByComparingTo("600");
        assertThat(r.status()).isEqualTo("PARTIALLY_PAID");
        verify(stockMutationService).issueStock(eq(camera), eq(branch), eq(2), eq(StockMovementType.SUPPLIER_SETTLEMENT),
                any(), eq(user), eq(StockReferenceType.DEBT_SETTLEMENT), any());
    }

    @Test
    void theSameProductCannotBeGivenBackBeyondWhatWasBoughtOrOwed() {
        assertThatThrownBy(() -> service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_SAME, null,
                new ExchangeSettlementRequest.Line(item.getId(), camera.getId(), 6, null))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("Only 5");

        // 4 earlier units were already returned: 1 is left, and 2 is too many
        when(paymentItemRepository.exchangedQuantity(item.getId())).thenReturn(4L);
        assertThatThrownBy(() -> service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_SAME, null,
                new ExchangeSettlementRequest.Line(item.getId(), camera.getId(), 2, null))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("Only 1");
        verify(stockMutationService, never()).issueStock(any(), any(), anyInt(), any(), any(), any(), any(), any());
    }

    // ------------------------------------------------------------------ different product

    @Test
    void aDifferentProductWorthLessLeavesTheRestOwedAndAMoneyTopUpCanCoverIt() {
        stockCosts(lens, 3, "100");

        // 3 lenses valued at 150 = 450 against 1000 owed, plus 100 in cash now -> 450 still owed
        DebtResponse r = service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT, new BigDecimal("100"),
                new ExchangeSettlementRequest.Line(null, lens.getId(), 3, new BigDecimal("150"))));

        assertThat(r.paidAmount()).isEqualByComparingTo("550");
        assertThat(r.remainingAmount()).isEqualByComparingTo("450");
    }

    @Test
    void aDifferentProductWorthMoreThanIsOwedClearsTheCreditAndTheSupplierPaysTheDifference() {
        stockCosts(lens, 10, "100");
        var captor = org.mockito.ArgumentCaptor.forClass(DebtPayment.class);

        // 10 lenses at 130 = 1300 against 1000 owed: credit cleared, 300 is paid back to us; they cost us 1000 -> gain 300
        DebtResponse r = service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT, null,
                new ExchangeSettlementRequest.Line(null, lens.getId(), 10, new BigDecimal("130"))));

        assertThat(r.remainingAmount()).isEqualByComparingTo("0");
        assertThat(r.status()).isEqualTo("PAID");
        verify(paymentRepository, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
        DebtPayment saved = captor.getValue();
        assertThat(saved.getDebt()).isSameAs(debt);                                  // linked to the original credit
        assertThat(saved.getAmount()).isEqualByComparingTo("1000");
        assertThat(saved.getGoodsValue()).isEqualByComparingTo("1300");
        assertThat(saved.getCashReceived()).isEqualByComparingTo("300");
        assertThat(saved.getGoodsCost()).isEqualByComparingTo("1000");
        assertThat(saved.getBranch()).isSameAs(branch);
        assertThat(saved.getItems()).hasSize(1);
    }

    @Test
    void moneyPaidNextToAnExchangeAndCashReceivedBackAreRegisteredAsPayments() {
        stockCosts(lens, 3, "100");
        var captor = org.mockito.ArgumentCaptor.forClass(com.company.erp.payment.Payment.class);

        // 3 lenses at 150 = 450 + 100 cash now: money OUT 100, no cash back
        service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT, new BigDecimal("100"),
                new ExchangeSettlementRequest.Line(null, lens.getId(), 3, new BigDecimal("150"))));

        verify(moneyPaymentRepository).save(captor.capture());
        var out = captor.getValue();
        assertThat(out.getDirection()).isEqualTo(com.company.erp.payment.PaymentDirection.OUT);
        assertThat(out.getReferenceType()).isEqualTo(com.company.erp.payment.PaymentReferenceType.SUPPLIER_PAYMENT);
        assertThat(out.getReferenceId()).isEqualTo(debt.getId());     // linked to the original credit
        assertThat(out.getAmount()).isEqualByComparingTo("100");
        verify(financialTransactionService).record(eq(branch), eq(com.company.erp.finance.FinancialTransactionType.PAYMENT_OUT),
                eq(new BigDecimal("100.00")), any(), eq(com.company.erp.finance.FinancialReferenceType.DEBT_PAYMENT), any());
    }

    @Test
    void cashTheSupplierPaysBackIsRegisteredAsMoneyIn() {
        stockCosts(lens, 10, "100");
        var captor = org.mockito.ArgumentCaptor.forClass(com.company.erp.payment.Payment.class);

        service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT, null,
                new ExchangeSettlementRequest.Line(null, lens.getId(), 10, new BigDecimal("130"))));   // 1300 vs 1000 owed

        verify(moneyPaymentRepository).save(captor.capture());
        assertThat(captor.getValue().getDirection()).isEqualTo(com.company.erp.payment.PaymentDirection.IN);
        assertThat(captor.getValue().getAmount()).isEqualByComparingTo("300");
    }

    @Test
    void aMoneyRepaymentIsRegisteredAsAPaymentOutAtTheUsersBranch() {
        user.setBranch(branch);
        when(branchAccessService.currentUser()).thenReturn(new UserPrincipal(user));   // carries the branch now
        var captor = org.mockito.ArgumentCaptor.forClass(com.company.erp.payment.Payment.class);

        service.recordPayment(debt.getId(), new com.company.erp.debt.dto.DebtPaymentRequest(
                new BigDecimal("300"), null, com.company.erp.payment.PaymentMethod.CASH, null, null, null, null));

        verify(moneyPaymentRepository).save(captor.capture());
        var out = captor.getValue();
        assertThat(out.getDirection()).isEqualTo(com.company.erp.payment.PaymentDirection.OUT);
        assertThat(out.getAmount()).isEqualByComparingTo("300");
        assertThat(out.getBranch()).isSameAs(branch);
        assertThat(debt.getRemainingAmount()).isEqualByComparingTo("700");
    }

    // ------------------------------------------------------------------ the branch a credit belongs to

    private Branch otherBranch() {
        Branch home = new Branch();
        home.setName("Bole");
        home.setId(UUID.randomUUID());
        when(branchRepository.findById(home.getId())).thenReturn(Optional.of(home));
        return home;
    }

    @Test
    void aSupplierCreditIsAlwaysPaidAtTheBranchItBelongsTo() {
        Branch home = otherBranch();
        debt.setBranch(home);   // a supplier credit
        var captor = org.mockito.ArgumentCaptor.forClass(com.company.erp.payment.Payment.class);

        // even if another branch is named, the money is booked where the credit came from
        service.recordPayment(debt.getId(), new com.company.erp.debt.dto.DebtPaymentRequest(
                new BigDecimal("100"), null, com.company.erp.payment.PaymentMethod.CASH, null, null, branch.getId(), null));

        verify(moneyPaymentRepository).save(captor.capture());
        assertThat(captor.getValue().getBranch()).isSameAs(home);
    }

    @Test
    void aBankLoanDefaultsToItsOwnBranchButMayBePaidFromAnotherOne() {
        Branch home = otherBranch();
        debt.setDebtType(DebtType.BANK_LOAN);
        debt.setBranch(home);
        var captor = org.mockito.ArgumentCaptor.forClass(com.company.erp.payment.Payment.class);

        service.recordPayment(debt.getId(), new com.company.erp.debt.dto.DebtPaymentRequest(
                new BigDecimal("100"), null, com.company.erp.payment.PaymentMethod.CASH, null, null, null, null));
        service.recordPayment(debt.getId(), new com.company.erp.debt.dto.DebtPaymentRequest(
                new BigDecimal("100"), null, com.company.erp.payment.PaymentMethod.CASH, null, null, branch.getId(), null));

        verify(moneyPaymentRepository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues().get(0).getBranch()).isSameAs(home);     // nothing named: the credit's branch
        assertThat(captor.getAllValues().get(1).getBranch()).isSameAs(branch);   // another branch chosen: allowed
    }

    @Test
    void theCreditsOwnProductMustGoThroughTheSameProductOption() {
        assertThatThrownBy(() -> service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT, null,
                new ExchangeSettlementRequest.Line(null, camera.getId(), 1, new BigDecimal("200")))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("same product");
    }

    @Test
    void moneyPaidAlongsideCannotExceedWhatIsStillOwedAfterTheGoods() {
        assertThatThrownBy(() -> service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT,
                new BigDecimal("600"), new ExchangeSettlementRequest.Line(null, lens.getId(), 3, new BigDecimal("150")))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("550");
        verify(stockMutationService, never()).issueStock(any(), any(), anyInt(), any(), any(), any(), any(), any());
    }

    @Test
    void aSettledCreditCannotBeSettledAgain() {
        debt.setStatus(DebtStatus.PAID);

        assertThatThrownBy(() -> service.settleByExchange(debt.getId(), request(DebtSettlementType.EXCHANGE_DIFFERENT, null,
                new ExchangeSettlementRequest.Line(null, lens.getId(), 1, new BigDecimal("10")))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("already fully paid");
    }

    @Test
    void goodsWorthMoreThanIsOwedLeaveTheDifferenceAsALoanTheOtherSideOwesWhenItIsNotPaidBack() {
        stockCosts(lens, 10, "100");
        when(customerRepository.findFirstByNameIgnoreCaseAndActiveTrue(any())).thenReturn(java.util.Optional.empty());
        when(customerRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var line = new ExchangeSettlementRequest.Line(null, lens.getId(), 10, new BigDecimal("130"));

        // 1300 of goods against 1000 owed, and the 300 difference was NOT paid back (flag false)
        DebtResponse r = service.settleByExchange(debt.getId(), new ExchangeSettlementRequest(
                DebtSettlementType.EXCHANGE_DIFFERENT, branch.getId(), null, List.of(line), null, null, null, null, null, false));

        assertThat(r.remainingAmount()).isEqualByComparingTo("0");
        verify(loanService).createFromDebtExcess(any(), eq(branch), eq(new BigDecimal("300.00")), eq(debt.getId()), any());
        verify(moneyPaymentRepository, never()).save(any());   // no cash came in, so none is registered
    }

    @Test
    void aBranchUserOnlySeesTheirOwnBranchsCreditNotAnotherBranchsNorABusinessWideOne() {
        Branch mine = new Branch();
        mine.setId(UUID.randomUUID());
        Branch other = new Branch();
        other.setId(UUID.randomUUID());
        User storeUser = new User();
        storeUser.setId(UUID.randomUUID());
        storeUser.setName("Store manager");
        storeUser.setRole(Role.STORE_MANAGER);
        storeUser.setBranch(mine);
        when(branchAccessService.currentUser()).thenReturn(new UserPrincipal(storeUser));

        debt.setBranch(other);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.get(debt.getId()))
                .isInstanceOf(com.company.erp.common.exception.ResourceNotFoundException.class);

        debt.setBranch(null);   // a bank loan entered for the whole business: only the Super Admin sees it
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.get(debt.getId()))
                .isInstanceOf(com.company.erp.common.exception.ResourceNotFoundException.class);

        debt.setBranch(mine);
        assertThat(service.get(debt.getId()).id()).isEqualTo(debt.getId());
    }
}
