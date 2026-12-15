package com.company.erp.loan.dto;

import com.company.erp.payment.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/**
 * The borrower gave back some of the original products. Each item names the sale line (allocation) and how many units.
 * If they are worth more than is still owed, the difference is paid back in money (paymentMethod / bankId).
 */
public record LoanReturnRequest(
        @NotEmpty @Valid List<Item> items,
        PaymentMethod paymentMethod,
        UUID bankId,
        @Size(max = 255) String accountReference,
        @Size(max = 400) String note
) {
    public record Item(@NotNull UUID saleBatchAllocationId, @Min(1) int quantity) {
    }
}
