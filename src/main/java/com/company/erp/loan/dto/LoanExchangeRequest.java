package com.company.erp.loan.dto;

import com.company.erp.payment.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The borrower gave other products instead. Each line is a product received, how many, and the agreed value of each.
 * Their value is credited to the loan; if it is more than is still owed we pay the difference back in money. cashReceived
 * is optional money the borrower pays in the same step toward what is still owed after the goods.
 */
public record LoanExchangeRequest(
        @NotEmpty @Valid List<Line> lines,
        @DecimalMin(value = "0.0") BigDecimal cashReceived,
        PaymentMethod method,
        UUID bankId,
        @Size(max = 255) String accountReference,
        @Size(max = 400) String note
) {
    public record Line(@NotNull UUID productId, @Min(1) int quantity, @NotNull @DecimalMin(value = "0.0") BigDecimal unitValue) {
    }
}
