package com.company.erp.loan;

import com.company.erp.branch.Branch;
import com.company.erp.common.audit.BaseEntity;
import com.company.erp.customer.Customer;
import com.company.erp.sales.Sale;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * A credit balance owed by a Customer, created from exactly one Sale (spec
 * section 15 / ERD) - or, for kind DEBT_EXCESS, from the settlement of a credit (no sale). Created by
 * {@code LoanService.createFromSale} (or createFromDebtExcess),
 * called from {@code PosCheckoutService} in the same transaction as the sale
 * itself, whenever that sale's remainingAmount > 0 - never created any other
 * way, so every Loan traces back to a real unpaid balance on a real sale.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "loans", uniqueConstraints = {
        @UniqueConstraint(name = "uk_loan_sale", columnNames = "sale_id")
})
public class Loan extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private Customer customer;

    /** The sale this loan came from; empty only for DEBT_EXCESS loans (see sourceDebtId). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sale_id")
    private Sale sale;

    /** For DEBT_EXCESS: the credit whose settlement left the lender owing the difference. */
    @Column(name = "source_debt_id")
    private java.util.UUID sourceDebtId;

    @Column(length = 400)
    private String note;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "branch_id", nullable = false)
    private Branch branch;

    @Column(name = "original_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal originalAmount;

    @Column(name = "paid_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal paidAmount = BigDecimal.ZERO;

    @Column(name = "remaining_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal remainingAmount;

    /** Only ever OPEN / PARTIALLY_PAID / PAID - see {@link LoanStatus}. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LoanStatus status;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    /** CREDIT_SALE (a sale not paid in full), STORE_CREDIT (products given to a neighbouring store) or DEBT_EXCESS. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private LoanKind kind = LoanKind.CREDIT_SALE;
}
