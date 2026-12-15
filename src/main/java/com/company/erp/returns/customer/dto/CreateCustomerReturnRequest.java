package com.company.erp.returns.customer.dto;

import com.company.erp.payment.PaymentMethod;
import com.company.erp.returns.customer.CustomerReturnSettlementType;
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
 * settlementType (default MONEY_REFUND) says how the customer is made whole; everything that is not settled at once
 * stays an OPEN obligation in My Credits & Loans, due on expectedDate.
 * <ul>
 *   <li>MONEY_REFUND: refundNow is the money paid back now (empty = all of it); the rest is owed.</li>
 *   <li>EXCHANGE_SAME / EXCHANGE_DIFFERENT: exchangeLines are the products given to the customer now (empty = all later);
 *       refundNow is optional money paid now toward what is still owed after the goods. A different product
 *       worth more than is owed is paid for by the customer (cash received).</li>
 * </ul>
 * paymentMethod / bankId / accountReference describe any money that moves now.
 */
public record CreateCustomerReturnRequest(
        @NotNull UUID saleId,
        @NotEmpty @Valid List<CreateCustomerReturnItemRequest> items,
        CustomerReturnSettlementType settlementType,
        LocalDate expectedDate,
        @DecimalMin(value = "0.0") BigDecimal refundNow,
        PaymentMethod paymentMethod,
        UUID bankId,
        @Size(max = 255) String accountReference,
        @Valid List<ExchangeLine> exchangeLines
) {
    /** The original form: a plain return, refunded in full now. */
    public CreateCustomerReturnRequest(UUID saleId, List<CreateCustomerReturnItemRequest> items) {
        this(saleId, items, null, null, null, null, null, null, null);
    }

    /** A product given to the customer now. unitValue only matters for a different product (the agreed value each). */
    public record ExchangeLine(
            @NotNull UUID productId,
            @Min(1) int quantity,
            @DecimalMin(value = "0.0") BigDecimal unitValue
    ) {
    }
}
