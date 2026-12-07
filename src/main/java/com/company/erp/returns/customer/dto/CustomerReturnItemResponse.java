package com.company.erp.returns.customer.dto;

import com.company.erp.returns.customer.CustomerReturnItem;

import java.math.BigDecimal;
import java.util.UUID;

public record CustomerReturnItemResponse(
        UUID id,
        UUID saleBatchAllocationId,
        UUID productId,
        String productName,
        String batchNumber,
        int quantityReturned,
        boolean restocked,
        BigDecimal refundAmount,
        /** Units of this batch line that were sold, the price each was sold at, and how many have come back in all returns. */
        int soldQuantity,
        BigDecimal unitPrice,
        int totalReturnedQuantity
) {
    public static CustomerReturnItemResponse from(CustomerReturnItem item) {
        return from(item, item.getQuantityReturned());
    }

    public static CustomerReturnItemResponse from(CustomerReturnItem item, int totalReturnedQuantity) {
        var allocation = item.getSaleBatchAllocation();
        return new CustomerReturnItemResponse(
                item.getId(), allocation.getId(),
                allocation.getSaleItem().getProduct().getId(),
                allocation.getSaleItem().getProduct().getName(),
                allocation.getBatch().getBatchNumber(),
                item.getQuantityReturned(), item.isRestocked(), item.getRefundAmount(),
                allocation.getQuantityAllocated(), allocation.getSaleItem().getUnitPrice(), totalReturnedQuantity);
    }
}
