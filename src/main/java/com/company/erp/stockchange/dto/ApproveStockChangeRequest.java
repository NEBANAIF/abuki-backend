package com.company.erp.stockchange.dto;

import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;

/**
 * Optional body of an approval. costPrice is the cost per unit the approver gives a batch that was entered without one
 * (by someone who cannot see costs). It is ignored when the batch already has a cost.
 */
public record ApproveStockChangeRequest(@DecimalMin(value = "0.0") BigDecimal costPrice) {
}
