package com.company.erp.warehouse.dto;

import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;

/**
 * Optional body of an approval. costPrice is the cost per unit the approver gives received stock - the operator who
 * recorded it does not enter one. Needed to approve a receipt; ignored for a give-out.
 */
public record ApproveWarehouseEntryRequest(@DecimalMin(value = "0.0") BigDecimal costPrice) {
}
