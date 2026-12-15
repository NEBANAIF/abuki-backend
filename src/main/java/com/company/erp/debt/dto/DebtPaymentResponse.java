package com.company.erp.debt.dto;

import com.company.erp.debt.DebtPayment;
import com.company.erp.debt.DebtPaymentItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * One settlement step of a credit. type is MONEY or an exchange; amount is everything credited to the credit.
 * For an exchange, goodsValue is the value of the goods given and cashReceived the part above what was still owed.
 */
public record DebtPaymentResponse(
        UUID id,
        BigDecimal amount,
        LocalDate paymentDate,
        String method,
        String reference,
        String note,
        String createdByName,
        Instant createdAt,
        String type,
        BigDecimal goodsValue,
        BigDecimal cashReceived,
        List<Line> items
) {
    public record Line(String productName, String unit, int quantity, BigDecimal unitValue, BigDecimal lineValue) {
        static Line from(DebtPaymentItem i) {
            return new Line(i.getProduct().getName(), i.getProduct().getUnit(), i.getQuantity(), i.getUnitValue(), i.getLineValue());
        }
    }

    public static DebtPaymentResponse from(DebtPayment p) {
        return new DebtPaymentResponse(p.getId(), p.getAmount(), p.getPaymentDate(),
                p.getMethod() == null ? null : p.getMethod().name(),
                p.getReference(), p.getNote(), p.getCreatedBy().getName(), p.getCreatedAt(),
                p.getSettlementType().name(), p.getGoodsValue(), p.getCashReceived(),
                p.getItems().stream().map(Line::from).toList());
    }
}
