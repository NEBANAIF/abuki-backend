package com.company.erp.debt.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** What giving some units of a product would be worth by default: what they cost us (FIFO), and how many we hold. */
public record ExchangeQuoteResponse(UUID productId, String productName, String unit, int available, BigDecimal unitCost) {
}
