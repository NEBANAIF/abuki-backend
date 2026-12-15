package com.company.erp.debt.dto;

import com.company.erp.debt.DebtItem;

import java.math.BigDecimal;
import java.util.UUID;

/** A product behind a credit, with how many units have already been given back to the supplier in exchanges. */
public record DebtItemResponse(
        UUID id,
        UUID productId,
        String productName,
        String unit,
        int quantity,
        BigDecimal unitCost,
        int exchangedQuantity
) {
    public static DebtItemResponse from(DebtItem i, int exchangedQuantity) {
        return new DebtItemResponse(i.getId(), i.getProduct().getId(), i.getProduct().getName(), i.getProduct().getUnit(),
                i.getQuantity(), i.getUnitCost(), exchangedQuantity);
    }
}
