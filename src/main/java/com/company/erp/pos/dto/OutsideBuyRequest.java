package com.company.erp.pos.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * "I bought this next door to sell it": what the item is (name - used when it is not a registered product), how many
 * units were bought outside (empty = all units on the line), what each unit cost, who sold it, and how much has been
 * paid to them so far (empty = paid in full; 0 = all still owed).
 */
public record OutsideBuyRequest(
        @Size(max = 200) String name,
        Integer quantity,
        @DecimalMin(value = "0.0", message = "must be 0 or more") BigDecimal unitCost,
        @Size(max = 200) String sellerName,
        @DecimalMin(value = "0.0", message = "must be 0 or more") BigDecimal amountPaid
) {
}
