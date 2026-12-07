package com.company.erp.loan;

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

/** One product line received in a loan settlement. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "loan_settlement_items")
public class LoanSettlementItem extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "settlement_id", nullable = false)
    private LoanSettlement settlement;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "unit_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal unitValue;

    @Column(name = "line_value", nullable = false, precision = 14, scale = 2)
    private BigDecimal lineValue;
}
