package com.company.erp.dashboard;

import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.dashboard.dto.RevenueBreakdownResponse;
import com.company.erp.dashboard.dto.RevenueBreakdownResponse.Day;
import com.company.erp.dashboard.dto.RevenueBreakdownResponse.ProductLine;
import com.company.erp.returns.customer.CustomerReturnItemRepository;
import com.company.erp.sales.SaleItemRepository;
import com.company.erp.sales.SaleRepository;
import com.company.erp.security.BranchAccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Backs the page that opens when Revenue is clicked on the dashboard. It does not invent a second revenue: it reads the
 * same sales (completed, in the period, in the caller's branches) and the same customer refunds the P&L uses, and lays
 * them out by day and by product so the total can be checked line by line.
 */
@Service
@RequiredArgsConstructor
public class RevenueBreakdownService {

    private final BranchAccessService branchAccessService;
    private final SaleRepository saleRepository;
    private final SaleItemRepository saleItemRepository;
    private final CustomerReturnItemRepository customerReturnItemRepository;

    /** Mutable per-day/period product tally. */
    private static final class Tally {
        final UUID productId;
        final String name;
        final String sku;
        long quantity;
        BigDecimal amount = BigDecimal.ZERO;
        long refundedQuantity;
        BigDecimal refunded = BigDecimal.ZERO;

        Tally(UUID productId, String name, String sku) {
            this.productId = productId;
            this.name = name;
            this.sku = sku;
        }

        ProductLine toLine() {
            return new ProductLine(productId, name, sku, quantity, amount, refundedQuantity, refunded,
                    amount.subtract(refunded));
        }
    }

    @Transactional(readOnly = true)
    public RevenueBreakdownResponse getBreakdown(BranchAccessService.BranchScope scope, UUID specificBranchId,
                                                  LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessRuleViolationException("'from' date must not be after 'to' date");
        }
        List<UUID> branchIds = branchAccessService.resolveReadableBranchIds(scope, specificBranchId);
        ZoneId zone = ZoneId.systemDefault();
        Instant fromInstant = from.atStartOfDay(zone).toInstant();
        Instant toInstant = to.plusDays(1).atStartOfDay(zone).toInstant().minusNanos(1);

        // day -> figures. TreeMap keeps the days oldest first.
        Map<LocalDate, BigDecimal[]> sales = new TreeMap<>();   // [salesCount, salesTotal, discounts]
        for (Object[] row : saleRepository.dailySalesSummary(branchIds, "COMPLETED", fromInstant, toInstant)) {
            sales.put(day(row[0], zone), new BigDecimal[]{num(row[1]), num(row[2]), num(row[3])});
        }

        Map<LocalDate, Map<UUID, Tally>> productsByDay = new TreeMap<>();
        for (Object[] row : saleItemRepository.dailyProductSales(branchIds, "COMPLETED", fromInstant, toInstant)) {
            UUID productId = uuid(row[1]);
            Tally t = productsByDay.computeIfAbsent(day(row[0], zone), d -> new LinkedHashMap<>())
                    .computeIfAbsent(productId, id -> new Tally(id, (String) row[2], (String) row[3]));
            t.quantity += num(row[4]).longValue();
            t.amount = t.amount.add(num(row[5]));
        }

        // Voided sales: same shape, kept apart so they never reach the revenue figure.
        Map<LocalDate, BigDecimal[]> voided = new TreeMap<>();   // [count, total]
        for (Object[] row : saleRepository.dailySalesSummary(branchIds, "CANCELLED", fromInstant, toInstant)) {
            voided.put(day(row[0], zone), new BigDecimal[]{num(row[1]), num(row[2])});
        }
        Map<LocalDate, Map<UUID, Tally>> voidedProductsByDay = new TreeMap<>();
        for (Object[] row : saleItemRepository.dailyProductSales(branchIds, "CANCELLED", fromInstant, toInstant)) {
            Tally t = voidedProductsByDay.computeIfAbsent(day(row[0], zone), d -> new LinkedHashMap<>())
                    .computeIfAbsent(uuid(row[1]), id -> new Tally(id, (String) row[2], (String) row[3]));
            t.quantity += num(row[4]).longValue();
            t.amount = t.amount.add(num(row[5]));
        }

        Map<LocalDate, BigDecimal> refundsByDay = new TreeMap<>();
        for (Object[] row : customerReturnItemRepository.dailyProductRefunds(branchIds, fromInstant, toInstant)) {
            LocalDate d = day(row[0], zone);
            UUID productId = uuid(row[1]);
            BigDecimal refunded = num(row[3]);
            refundsByDay.merge(d, refunded, BigDecimal::add);
            // A refund is booked on the day of the return, which may be a day the product did not sell:
            // it still belongs on that day's list so the day adds up.
            Tally t = productsByDay.computeIfAbsent(d, k -> new LinkedHashMap<>()).get(productId);
            if (t == null) {
                var p = saleItemProduct(productId);
                t = new Tally(productId, p[0], p[1]);
                productsByDay.get(d).put(productId, t);
            }
            t.refundedQuantity += num(row[2]).longValue();
            t.refunded = t.refunded.add(refunded);
        }

        java.util.TreeSet<LocalDate> allDays = new java.util.TreeSet<>(sales.keySet());
        allDays.addAll(refundsByDay.keySet());
        allDays.addAll(voided.keySet());

        List<Day> days = new ArrayList<>();
        Map<UUID, Tally> periodProducts = new LinkedHashMap<>();
        long totalCount = 0;
        BigDecimal totalSales = BigDecimal.ZERO, totalDiscounts = BigDecimal.ZERO, totalRefunds = BigDecimal.ZERO;
        long totalVoidedCount = 0;
        BigDecimal totalVoided = BigDecimal.ZERO;
        Map<UUID, Tally> periodVoidedProducts = new LinkedHashMap<>();

        for (LocalDate d : allDays) {
            BigDecimal[] s = sales.getOrDefault(d, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
            BigDecimal refunds = refundsByDay.getOrDefault(d, BigDecimal.ZERO);
            BigDecimal items = s[1].add(s[2]);   // sale total = items - discount
            List<ProductLine> lines = productsByDay.getOrDefault(d, Map.of()).values().stream()
                    .map(Tally::toLine)
                    .sorted(Comparator.comparing(ProductLine::amount).reversed())
                    .toList();
            BigDecimal[] v = voided.getOrDefault(d, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
            List<ProductLine> voidedLines = voidedProductsByDay.getOrDefault(d, Map.of()).values().stream()
                    .map(Tally::toLine)
                    .sorted(Comparator.comparing(ProductLine::amount).reversed())
                    .toList();
            days.add(new Day(d, s[0].longValue(), items, s[2], s[1], refunds, s[1].subtract(refunds),
                    v[0].longValue(), v[1], lines, voidedLines));
            totalVoidedCount += v[0].longValue();
            totalVoided = totalVoided.add(v[1]);
            for (var t : voidedProductsByDay.getOrDefault(d, Map.of()).values()) {
                Tally all = periodVoidedProducts.computeIfAbsent(t.productId, id -> new Tally(id, t.name, t.sku));
                all.quantity += t.quantity;
                all.amount = all.amount.add(t.amount);
            }

            totalCount += s[0].longValue();
            totalSales = totalSales.add(s[1]);
            totalDiscounts = totalDiscounts.add(s[2]);
            totalRefunds = totalRefunds.add(refunds);
            for (var t : productsByDay.getOrDefault(d, Map.of()).values()) {
                Tally all = periodProducts.computeIfAbsent(t.productId, id -> new Tally(id, t.name, t.sku));
                all.quantity += t.quantity;
                all.amount = all.amount.add(t.amount);
                all.refundedQuantity += t.refundedQuantity;
                all.refunded = all.refunded.add(t.refunded);
            }
        }

        List<ProductLine> products = periodProducts.values().stream()
                .map(Tally::toLine)
                .sorted(Comparator.comparing(ProductLine::net).reversed())
                .toList();

        List<ProductLine> voidedProducts = periodVoidedProducts.values().stream()
                .map(Tally::toLine)
                .sorted(Comparator.comparing(ProductLine::amount).reversed())
                .toList();

        return new RevenueBreakdownResponse(from, to, totalCount, totalSales.add(totalDiscounts), totalDiscounts,
                totalSales, totalRefunds, totalSales.subtract(totalRefunds), totalVoidedCount, totalVoided,
                days, products, voidedProducts);
    }

    /** Name and SKU of a product that only appears in a refund (it sold on an earlier day, outside the period). */
    private String[] saleItemProduct(UUID productId) {
        return saleItemRepository.findProductNameAndSku(productId).stream().findFirst()
                .map(r -> new String[]{(String) r[0], (String) r[1]})
                .orElse(new String[]{"Unknown product", null});
    }

    private static LocalDate day(Object dbValue, ZoneId zone) {
        Instant instant = dbValue instanceof Timestamp ts ? ts.toInstant() : (Instant) dbValue;
        return instant.atZone(zone).toLocalDate();
    }

    private static UUID uuid(Object value) {
        return value instanceof UUID u ? u : UUID.fromString(String.valueOf(value));
    }

    private static BigDecimal num(Object value) {
        if (value == null) return BigDecimal.ZERO;
        return value instanceof BigDecimal b ? b : new BigDecimal(value.toString());
    }
}
