package com.company.erp.debt.dto;

import com.company.erp.debt.DebtSettlementType;
import com.company.erp.payment.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Settle (part of) a credit by giving the supplier products. type is EXCHANGE_SAME (lines name the credit's own
 * items; they are valued at what they were bought for) or EXCHANGE_DIFFERENT (any other product, at an agreed unit value).
 * cashPaid is optional money paid in the same step toward what is still owed after the goods.
 */
public record ExchangeSettlementRequest(
        @NotNull DebtSettlementType type,
        @NotNull UUID branchId,
        LocalDate paymentDate,
        @NotEmpty @Valid List<Line> lines,
        @DecimalMin(value = "0.0") BigDecimal cashPaid,
        PaymentMethod method,
        @Size(max = 255) String reference,
        @Size(max = 400) String note,
        /** The registered bank, when the money in this step (paid, or received back) went through a bank. */
        UUID bankId,
        /**
         * Only matters when the goods are worth MORE than what is still owed. True: the other side paid the difference back
         * in money right now (registered as money in). False or absent: it has not - the difference becomes a loan it owes us.
         */
        Boolean excessPaidInCash
) {
    /** The older form without the choice: the difference is taken to have been paid back in money (as before). */
    public ExchangeSettlementRequest(DebtSettlementType type, UUID branchId, LocalDate paymentDate, List<Line> lines,
                                     BigDecimal cashPaid, PaymentMethod method, String reference, String note, UUID bankId) {
        this(type, branchId, paymentDate, lines, cashPaid, method, reference, note, bankId, Boolean.TRUE);
    }

    public record Line(
            UUID debtItemId,
            @NotNull UUID productId,
            @NotNull @Min(1) Integer quantity,
            @DecimalMin(value = "0.0") BigDecimal unitValue
    ) {
    }
}
