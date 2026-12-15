package com.company.erp.loan;

import com.company.erp.bank.BankResolver;
import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.branch.Branch;
import com.company.erp.common.audit.BaseEntity;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.customer.Customer;
import com.company.erp.finance.FinancialReferenceType;
import com.company.erp.finance.FinancialTransactionService;
import com.company.erp.finance.FinancialTransactionType;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.loan.dto.LoanExchangeRequest;
import com.company.erp.loan.dto.LoanReturnRequest;
import com.company.erp.payment.Payment;
import com.company.erp.payment.PaymentDirection;
import com.company.erp.payment.PaymentReferenceType;
import com.company.erp.payment.PaymentRepository;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.productbranch.ProductBranchAvailabilityService;
import com.company.erp.returns.customer.CustomerReturn;
import com.company.erp.returns.customer.CustomerReturnRepository;
import com.company.erp.returns.customer.CustomerReturnService;
import com.company.erp.returns.customer.dto.CustomerReturnResponse;
import com.company.erp.sales.Sale;
import com.company.erp.sales.SaleItem;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Settling a loan with products: balances, stock in, the difference in money, and the link back to the loan. */
@ExtendWith(MockitoExtension.class)
class LoanSettlementServiceTest {

    @Mock private LoanRepository loanRepository;
    @Mock private LoanSettlementRepository loanSettlementRepository;
    @Mock private LoanService loanService;
    @Mock private CustomerReturnService customerReturnService;
    @Mock private CustomerReturnRepository customerReturnRepository;
    @Mock private BranchAccessService branchAccessService;
    @Mock private UserRepository userRepository;
    @Mock private ProductRepository productRepository;
    @Mock private ProductBatchRepository productBatchRepository;
    @Mock private ProductBranchAvailabilityService productBranchAvailabilityService;
    @Mock private StockMutationService stockMutationService;
    @Mock private PaymentRepository paymentRepository;
    @Mock private BankResolver bankResolver;
    @Mock private FinancialTransactionService financialTransactionService;

    private LoanSettlementService service;
    private User user;
    private Branch branch;
    private Product sugar;   // what was borrowed
    private Product rice;    // something else
    private Loan loan;

    @BeforeEach
    void setUp() {
        service = new LoanSettlementService(loanRepository, loanSettlementRepository, loanService, customerReturnService,
                customerReturnRepository, branchAccessService, userRepository, productRepository, productBatchRepository,
                productBranchAvailabilityService, stockMutationService, paymentRepository, bankResolver,
                financialTransactionService);
        user = new User();
        user.setName("Cashier");
        user.setRole(Role.SUPER_ADMIN);
        id(user);
        branch = new Branch();
        branch.setName("Shop");
        id(branch);
        sugar = product("Sugar");
        rice = product("Rice");

        Customer store = new Customer();
        store.setName("Next-door store");
        id(store);
        Sale sale = new Sale();
        id(sale);
        sale.setSaleNumber("S-1");
        SaleItem item = new SaleItem();
        item.setProduct(sugar);
        item.setQuantity(10);
        item.setUnitPrice(BigDecimal.valueOf(100));
        sale.addItem(item);

        loan = new Loan();
        id(loan);
        loan.setCustomer(store);
        loan.setSale(sale);
        loan.setBranch(branch);
        loan.setOriginalAmount(BigDecimal.valueOf(1000));
        loan.setPaidAmount(BigDecimal.ZERO);
        loan.setRemainingAmount(BigDecimal.valueOf(1000));
        loan.setStatus(LoanStatus.OPEN);
        loan.setKind(LoanKind.STORE_CREDIT);

        lenient().when(loanRepository.findById(loan.getId())).thenReturn(Optional.of(loan));
        lenient().when(branchAccessService.currentUser()).thenReturn(new UserPrincipal(user));
        lenient().when(userRepository.findById(user.getId())).thenReturn(Optional.of(user));
        lenient().when(productRepository.findById(rice.getId())).thenReturn(Optional.of(rice));
        lenient().when(productRepository.findById(sugar.getId())).thenReturn(Optional.of(sugar));
        lenient().when(productBranchAvailabilityService.allowedProductIds(branch.getId()))
                .thenReturn(Set.of(rice.getId(), sugar.getId()));
        lenient().when(loanSettlementRepository.save(any(LoanSettlement.class))).thenAnswer(inv -> {
            LoanSettlement st = inv.getArgument(0);
            if (st.getId() == null) {
                id(st);
            }
            return st;
        });
    }

    private Product product(String name) {
        Product p = new Product();
        p.setName(name);
        p.setUnit("kg");
        id(p);
        return p;
    }

    private static void id(BaseEntity e) {
        try {
            Field f = BaseEntity.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(e, UUID.randomUUID());
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private LoanExchangeRequest exchange(BigDecimal cashReceived, LoanExchangeRequest.Line... lines) {
        return new LoanExchangeRequest(List.of(lines), cashReceived, null, null, null, null);
    }

    // ------------------------------------------------------------------ exchange different product

    @Test
    void receivingAnotherProductCreditsItsAgreedValueAndPutsItInStock() {
        service.settleByExchange(loan.getId(), exchange(null,
                new LoanExchangeRequest.Line(rice.getId(), 5, BigDecimal.valueOf(150))));   // 750 of 1000 owed

        verify(stockMutationService).receiveStock(eq(rice), eq(branch), eq(5), eq(new BigDecimal("150.00")), any(LocalDate.class),
                eq(StockMovementType.LOAN_SETTLEMENT_IN), any(), eq(user), eq(StockReferenceType.LOAN_SETTLEMENT), any());
        verify(loanService).applyGoodsSettlement(loan, new BigDecimal("750.00"));
        verify(paymentRepository, never()).save(any());   // no money moved
        var saved = ArgumentCaptor.forClass(LoanSettlement.class);
        verify(loanSettlementRepository, org.mockito.Mockito.atLeastOnce()).save(saved.capture());
        LoanSettlement st = saved.getValue();
        assertThat(st.getLoan()).isSameAs(loan);                                    // linked to the loan
        assertThat(st.getSettlementType()).isEqualTo(LoanSettlementType.EXCHANGE_DIFFERENT);
        assertThat(st.getAmountCredited()).isEqualByComparingTo("750");
        assertThat(st.getCashPaidOut()).isEqualByComparingTo("0");
        assertThat(st.getItems()).hasSize(1);
    }

    @Test
    void productsWorthMoreThanIsOwedAreCreditedUpToTheBalanceAndTheDifferenceIsPaidBack() {
        service.settleByExchange(loan.getId(), exchange(null,
                new LoanExchangeRequest.Line(rice.getId(), 8, BigDecimal.valueOf(150))));   // 1200 vs 1000 owed

        verify(loanService).applyGoodsSettlement(loan, new BigDecimal("1000.00"));
        var paid = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(paid.capture());
        assertThat(paid.getValue().getDirection()).isEqualTo(PaymentDirection.OUT);
        assertThat(paid.getValue().getAmount()).isEqualByComparingTo("200");
        assertThat(paid.getValue().getReferenceType()).isEqualTo(PaymentReferenceType.LOAN_PAYMENT);
        assertThat(paid.getValue().getReferenceId()).isEqualTo(loan.getId());
        verify(financialTransactionService).record(eq(branch), eq(FinancialTransactionType.PAYMENT_OUT),
                eq(new BigDecimal("200.00")), any(), eq(FinancialReferenceType.LOAN_SETTLEMENT), any());
    }

    @Test
    void moneyReceivedNextToTheGoodsGoesThroughAnOrdinaryLoanPayment() {
        service.settleByExchange(loan.getId(), exchange(BigDecimal.valueOf(250),
                new LoanExchangeRequest.Line(rice.getId(), 5, BigDecimal.valueOf(150))));   // 750 goods + 250 cash = 1000

        var payment = ArgumentCaptor.forClass(com.company.erp.loan.dto.RecordLoanPaymentRequest.class);
        verify(loanService).recordPayment(eq(loan.getId()), payment.capture());
        assertThat(payment.getValue().amount()).isEqualByComparingTo("250");
    }

    @Test
    void moneyReceivedCannotExceedWhatIsStillOwedAfterTheGoods() {
        assertThatThrownBy(() -> service.settleByExchange(loan.getId(), exchange(BigDecimal.valueOf(300),
                new LoanExchangeRequest.Line(rice.getId(), 5, BigDecimal.valueOf(150)))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("250");
        verify(stockMutationService, never()).receiveStock(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    void theBorrowedProductItselfMustGoThroughReturnSameProduct() {
        assertThatThrownBy(() -> service.settleByExchange(loan.getId(), exchange(null,
                new LoanExchangeRequest.Line(sugar.getId(), 1, BigDecimal.valueOf(100)))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("Return same product");
    }

    @Test
    void aClosedLoanCannotBeSettledAgain() {
        loan.setStatus(LoanStatus.PAID);

        assertThatThrownBy(() -> service.settleByExchange(loan.getId(), exchange(null,
                new LoanExchangeRequest.Line(rice.getId(), 1, BigDecimal.valueOf(100)))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("already fully settled");
    }

    // ------------------------------------------------------------------ return same product

    @Test
    void returningTheBorrowedProductIsACustomerReturnThatShrinksTheLoanAndIsLinkedToIt() {
        UUID allocationId = UUID.randomUUID();
        CustomerReturnResponse returned = mock(CustomerReturnResponse.class);
        UUID returnId = UUID.randomUUID();
        when(returned.id()).thenReturn(returnId);
        when(returned.refundAmount()).thenReturn(new BigDecimal("600"));
        when(customerReturnService.create(any())).thenAnswer(inv -> {
            loan.setRemainingAmount(new BigDecimal("400"));   // what the return does to the loan
            return returned;
        });
        CustomerReturn customerReturn = new CustomerReturn();
        id(customerReturn);
        when(customerReturnRepository.findById(returnId)).thenReturn(Optional.of(customerReturn));

        service.settleByReturn(loan.getId(), new LoanReturnRequest(
                List.of(new LoanReturnRequest.Item(allocationId, 6)), null, null, null, null));

        var saved = ArgumentCaptor.forClass(LoanSettlement.class);
        verify(loanSettlementRepository).save(saved.capture());
        LoanSettlement st = saved.getValue();
        assertThat(st.getSettlementType()).isEqualTo(LoanSettlementType.RETURN_SAME);
        assertThat(st.getLoan()).isSameAs(loan);
        assertThat(st.getCustomerReturn()).isSameAs(customerReturn);
        assertThat(st.getAmountCredited()).isEqualByComparingTo("600");
        assertThat(st.getCashPaidOut()).isEqualByComparingTo("0");   // fully covered by what was owed
    }

    @Test
    void goodsReturnedWorthMoreThanIsOwedHaveTheDifferenceRefundedInMoney() {
        CustomerReturnResponse returned = mock(CustomerReturnResponse.class);
        UUID returnId = UUID.randomUUID();
        when(returned.id()).thenReturn(returnId);
        when(returned.refundAmount()).thenReturn(new BigDecimal("1000"));
        loan.setRemainingAmount(new BigDecimal("700"));   // 300 was already paid in cash
        loan.setPaidAmount(new BigDecimal("300"));
        when(customerReturnService.create(any())).thenAnswer(inv -> {
            loan.setRemainingAmount(BigDecimal.ZERO);      // the return wipes out what was still owed (700)
            return returned;
        });
        CustomerReturn customerReturn = new CustomerReturn();
        id(customerReturn);
        when(customerReturnRepository.findById(returnId)).thenReturn(Optional.of(customerReturn));

        service.settleByReturn(loan.getId(), new LoanReturnRequest(
                List.of(new LoanReturnRequest.Item(UUID.randomUUID(), 10)), null, null, null, null));

        var saved = ArgumentCaptor.forClass(LoanSettlement.class);
        verify(loanSettlementRepository).save(saved.capture());
        assertThat(saved.getValue().getAmountCredited()).isEqualByComparingTo("700");
        assertThat(saved.getValue().getCashPaidOut()).isEqualByComparingTo("300");   // the customer paid 300 for goods now back
    }
}
