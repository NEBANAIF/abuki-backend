package com.company.erp.debt;

import com.company.erp.common.audit.BaseEntity;
import com.company.erp.product.Product;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/** One product line given to the supplier in an exchange settlement. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "debt_payment_items")
public class DebtPaymentItem extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private DebtPayment payment;

    /** The credit's own item this line returns (same-product exchange); null for a different product. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "debt_item_id")
    private DebtItem debtItem;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "unit_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal unitValue;

    @Column(name = "line_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal lineValue;

    /** What these units cost us (FIFO batch cost). */
    @Column(name = "cost_total", nullable = false, precision = 14, scale = 2)
    private BigDecimal costTotal;
}
