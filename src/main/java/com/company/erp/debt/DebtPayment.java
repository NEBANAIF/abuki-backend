package com.company.erp.debt;

import com.company.erp.branch.Branch;
import com.company.erp.common.audit.BaseEntity;
import com.company.erp.payment.PaymentMethod;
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
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** One repayment the business made against a Debt. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "debt_payments")
public class DebtPayment extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "debt_id", nullable = false)
    private Debt debt;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "payment_date", nullable = false)
    private LocalDate paymentDate;

    /** Null for a pure product exchange (no money moved). */
    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private PaymentMethod method;

    /** MONEY, or an exchange of products. amount is everything credited to the debt (money + goods applied). */
    @Enumerated(EnumType.STRING)
    @Column(name = "settlement_type", nullable = false, length = 20)
    private DebtSettlementType settlementType = DebtSettlementType.MONEY;

    /** Exchange: total agreed value of the goods given. */
    @Column(name = "goods_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal goodsValue = BigDecimal.ZERO;

    /** Exchange: what those goods cost us (batch cost). goodsValue - goodsCost is the gain / loss. */
    @Column(name = "goods_cost", nullable = false, precision = 14, scale = 2)
    private BigDecimal goodsCost = BigDecimal.ZERO;

    /** Exchange: the part of goodsValue above what was still owed - the supplier pays it back to us. */
    @Column(name = "cash_received", nullable = false, precision = 14, scale = 2)
    private BigDecimal cashReceived = BigDecimal.ZERO;

    /** Exchange: the branch the goods left from. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "branch_id")
    private Branch branch;

    @OneToMany(mappedBy = "payment", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<DebtPaymentItem> items = new ArrayList<>();

    public void addItem(DebtPaymentItem item) {
        item.setPayment(this);
        items.add(item);
    }

    /** Receipt / transfer reference, optional. */
    @Column(length = 255)
    private String reference;

    @Column(length = 500)
    private String note;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;
}
