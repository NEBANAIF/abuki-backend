package com.company.erp.debt.dto;

import com.company.erp.payment.PaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record DebtPaymentRequest(
        @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal amount,
        LocalDate paymentDate,
        @NotNull PaymentMethod method,
        @Size(max = 255) String reference,
        @Size(max = 400) String note,
        /** The branch the money was paid from (empty = the user's own branch). */
        UUID branchId,
        /** The registered bank, for a BANK payment. */
        UUID bankId
) {
}
