package com.company.erp.returns.customer.dto;

import com.company.erp.debt.Debt;
import com.company.erp.debt.DebtStatus;
import com.company.erp.returns.customer.CustomerReturn;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * settlementType says how the customer is made whole. settlementStatus is OPEN while part of the refund / exchange is
 * still owed (the obligation in My Credits & Loans: obligationId, owedAmount, settledAmount, remainingAmount, expectedDate),
 * and CLOSED once everything is settled - or when nothing was ever left owing.
 */
public record CustomerReturnResponse(
        UUID id,
        UUID saleId,
        String saleNumber,
        UUID customerId,
        String customerName,
        UUID branchId,
        String branchName,
        String status,
        String processedByName,
        BigDecimal refundAmount,
        Instant createdAt,
        List<CustomerReturnItemResponse> items,
        String settlementType,
        String settlementStatus,
        LocalDate expectedDate,
        UUID obligationId,
        BigDecimal owedAmount,
        BigDecimal settledAmount,
        BigDecimal remainingAmount,
        BigDecimal saleTotalAmount
) {
    public static CustomerReturnResponse from(CustomerReturn r) {
        return from(r, null);
    }

    public static CustomerReturnResponse from(CustomerReturn r, Debt obligation) {
        return from(r, obligation, null);
    }

    /** totalReturnedByAllocation (optional) gives, per batch line, how many units have come back in all returns. */
    public static CustomerReturnResponse from(CustomerReturn r, Debt obligation,
                                              java.util.function.ToIntFunction<UUID> totalReturnedByAllocation) {
        return new CustomerReturnResponse(
                r.getId(), r.getSale().getId(), r.getSale().getSaleNumber(),
                r.getCustomer() != null ? r.getCustomer().getId() : null,
                r.getCustomer() != null ? r.getCustomer().getName() : null,
                r.getBranch().getId(), r.getBranch().getName(),
                r.getStatus().name(), r.getProcessedBy().getName(), r.getRefundAmount(),
                r.getCreatedAt(), r.getItems().stream().map(i -> totalReturnedByAllocation == null
                        ? CustomerReturnItemResponse.from(i)
                        : CustomerReturnItemResponse.from(i, totalReturnedByAllocation.applyAsInt(i.getSaleBatchAllocation().getId()))).toList(),
                r.getSettlementType().name(), settlementStatus(obligation), r.getExpectedDate(),
                obligation == null ? null : obligation.getId(),
                obligation == null ? BigDecimal.ZERO : obligation.getTotalAmount(),
                obligation == null ? BigDecimal.ZERO : obligation.getPaidAmount(),
                obligation == null ? BigDecimal.ZERO : obligation.getRemainingAmount(),
                r.getSale().getTotalAmount());
    }

    /** OPEN while an obligation is still unsettled; otherwise CLOSED. */
    public static String settlementStatus(Debt obligation) {
        return obligation != null && obligation.getStatus() != DebtStatus.PAID ? "OPEN" : "CLOSED";
    }
}
