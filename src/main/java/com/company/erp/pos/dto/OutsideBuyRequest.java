package com.company.erp.pos.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * "I bought this next door to sell it": what the item is (name - used when it is not a registered product), how many
 * units were bought outside (empty = as many as are sold; more than sold is allowed - the rest stays in stock), what each unit cost, who sold it, and how much has been
 * paid to them so far (empty = paid in full; 0 = all still owed). What is paid now is registered as a payment out.
 */
public record OutsideBuyRequest(
        @Size(max = 200) String name,
        Integer quantity,
        @DecimalMin(value = "0.0", message = "must be 0 or more") BigDecimal unitCost,
        @Size(max = 200) String sellerName,
        @DecimalMin(value = "0.0", message = "must be 0 or more") BigDecimal amountPaid,
        /** How the part paid now was paid (empty = cash); bankId / accountReference go with a BANK payment. */
        com.company.erp.payment.PaymentMethod paymentMethod,
        java.util.UUID bankId,
        @Size(max = 255) String accountReference
) {
}
