package com.company.erp.transfer.dto;

import com.company.erp.transfer.StockTransferItem;

import java.util.List;
import java.util.UUID;

/** quantity = requested; shipped / received are null until those steps; discrepancy = shipped - received. */
public record TransferItemResponse(
        UUID productId,
        String productName,
        String sku,
        int quantity,
        List<TransferAllocationResponse> allocations,
        UUID id,
        Integer shippedQuantity,
        Integer receivedQuantity,
        Integer discrepancyQuantity
) {
    public static TransferItemResponse from(StockTransferItem item) {
        return new TransferItemResponse(
                item.getProduct().getId(), item.getProduct().getName(), item.getProduct().getSku(),
                item.getQuantity(),
                item.getAllocations().stream().map(TransferAllocationResponse::from).toList(),
                item.getId(), item.getShippedQuantity(), item.getReceivedQuantity(), item.getDiscrepancyQuantity());
    }
}
