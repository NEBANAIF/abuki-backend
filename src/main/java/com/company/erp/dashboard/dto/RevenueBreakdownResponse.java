package com.company.erp.dashboard.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The working behind the dashboard's Revenue figure for one period:
 *
 *   itemsTotal (what the products sold for)  - discounts  = salesTotal
 *   salesTotal                               - refunds    = revenue
 *
 * which is exactly how FinanceReportService.getPnL arrives at Revenue, so the two always agree.
 * Voided (cancelled) sales are NOT part of that calculation; they are listed beside it (voidedCount, voidedTotal and the
 * products on them) so nothing that was entered is hidden.
 * days (oldest first) carry the same figures per day, each with the products sold that day;
 * products is the whole period per product.
 */
public record RevenueBreakdownResponse(
        LocalDate from,
        LocalDate to,
        long salesCount,
        BigDecimal itemsTotal,
        BigDecimal discounts,
        BigDecimal salesTotal,
        BigDecimal refunds,
        BigDecimal revenue,
        long voidedCount,
        BigDecimal voidedTotal,
        List<Day> days,
        List<ProductLine> products,
        List<ProductLine> voidedProducts
) {
    public record Day(
            LocalDate date,
            long salesCount,
            BigDecimal itemsTotal,
            BigDecimal discounts,
            BigDecimal salesTotal,
            BigDecimal refunds,
            BigDecimal revenue,
            long voidedCount,
            BigDecimal voidedTotal,
            List<ProductLine> products,
            List<ProductLine> voidedProducts
    ) {
    }

    /** quantity/amount are what was sold; refundedQuantity/refunded what customers brought back; net = amount - refunded. */
    public record ProductLine(
            UUID productId,
            String name,
            String sku,
            long quantity,
            BigDecimal amount,
            long refundedQuantity,
            BigDecimal refunded,
            BigDecimal net
    ) {
    }
}
