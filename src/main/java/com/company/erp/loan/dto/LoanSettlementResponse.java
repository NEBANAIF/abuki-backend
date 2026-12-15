package com.company.erp.loan.dto;

import com.company.erp.loan.LoanSettlement;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** A product settlement step of a loan: what came in, what it was worth, how much of the loan it settled. */
public record LoanSettlementResponse(
        UUID id,
        String type,
        LocalDate settlementDate,
        BigDecimal amountCredited,
        BigDecimal goodsValue,
        BigDecimal cashPaidOut,
        String note,
        String createdByName,
        Instant createdAt,
        List<Line> items
) {
    public record Line(String productName, String unit, int quantity, BigDecimal unitValue, BigDecimal lineValue) {
    }

    public static LoanSettlementResponse from(LoanSettlement s) {
        return new LoanSettlementResponse(s.getId(), s.getSettlementType().name(), s.getSettlementDate(),
                s.getAmountCredited(), s.getGoodsValue(), s.getCashPaidOut(), s.getNote(), s.getCreatedBy().getName(),
                s.getCreatedAt(), s.getItems().stream().map(i -> new Line(i.getProduct().getName(), i.getProduct().getUnit(),
                        i.getQuantity(), i.getUnitValue(), i.getLineValue())).toList());
    }
}
