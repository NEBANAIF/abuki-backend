package com.company.erp.pos.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One line of a POS sale. {@code batchId} is optional: if set, the line sells from that one batch; if null, stock is
 * taken oldest-batch-first. {@code productId} may be null ONLY for an item bought next door ({@code outside}), which need
 * not be a registered product.
 */
public record CheckoutItemRequest(
        UUID productId,
        @Positive int quantity,
        @DecimalMin(value = "0.0", inclusive = true) BigDecimal unitPrice,
        UUID batchId,
        @Valid OutsideBuyRequest outside
) {
    /** The usual line: stock from the shelves. */
    public CheckoutItemRequest(UUID productId, int quantity, BigDecimal unitPrice, UUID batchId) {
        this(productId, quantity, unitPrice, batchId, null);
    }
}
