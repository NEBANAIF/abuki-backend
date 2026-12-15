package com.company.erp.loan.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** A product the loan's sale gave out, with how many units have already come back. */
public record LoanItemResponse(
        UUID allocationId,
        UUID productId,
        String productName,
        String unit,
        String batchNumber,
        int quantity,
        int returnedQuantity,
        BigDecimal unitPrice
) {
}
