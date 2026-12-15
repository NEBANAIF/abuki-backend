package com.company.erp.loan;

import com.company.erp.common.audit.BaseEntity;
import com.company.erp.returns.customer.CustomerReturn;
import com.company.erp.user.User;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * One step that settled (part of) a loan with products instead of money: the original products given back
 * (RETURN_SAME) or other products given instead (EXCHANGE_DIFFERENT). Linked to its loan; money payments stay
 * ordinary loan payments. amountCredited is how much of the loan this step settled.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "loan_settlements")
public class LoanSettlement extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "loan_id", nullable = false)
    private Loan loan;

    @Enumerated(EnumType.STRING)
    @Column(name = "settlement_type", nullable = false, length = 20)
    private LoanSettlementType settlementType;

    @Column(name = "settlement_date", nullable = false)
    private LocalDate settlementDate;

    @Column(name = "amount_credited", nullable = false, precision = 14, scale = 2)
    private BigDecimal amountCredited;

    /** Agreed value of the goods received (exchange) or returned (return). */
    @Column(name = "goods_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal goodsValue = BigDecimal.ZERO;

    /** The part of goodsValue above what was still owed: paid back to the borrower in money. */
    @Column(name = "cash_paid_out", nullable = false, precision = 14, scale = 2)
    private BigDecimal cashPaidOut = BigDecimal.ZERO;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_return_id")
    private CustomerReturn customerReturn;

    @Column(length = 400)
    private String note;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @OneToMany(mappedBy = "settlement", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<LoanSettlementItem> items = new ArrayList<>();

    public void addItem(LoanSettlementItem item) {
        item.setSettlement(this);
        items.add(item);
    }
}
