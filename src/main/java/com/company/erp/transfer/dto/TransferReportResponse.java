package com.company.erp.transfer.dto;

import com.company.erp.transfer.StockTransfer;
import com.company.erp.transfer.StockTransferItem;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The short report of a transfer: for each product what was requested, shipped and received and the discrepancy
 * (shipped - received), with totals, the sending and receiving branches and the final status.
 */
public record TransferReportResponse(
        UUID transferId,
        String transferNumber,
        String sourceBranchName,
        String destinationBranchName,
        String status,
        int requestedQuantity,
        int shippedQuantity,
        int receivedQuantity,
        int discrepancyQuantity,
        Instant completedAt,
        String completedByName,
        List<Line> lines
) {
    public record Line(String productName, String sku, int requested, int shipped, int received, int discrepancy) {
    }

    public static TransferReportResponse from(StockTransfer t) {
        List<Line> lines = t.getItems().stream().map(TransferReportResponse::line).toList();
        return new TransferReportResponse(
                t.getId(), t.getTransferNumber(), t.getSourceBranch().getName(), t.getDestinationBranch().getName(),
                t.getStatus().name(),
                lines.stream().mapToInt(Line::requested).sum(),
                lines.stream().mapToInt(Line::shipped).sum(),
                lines.stream().mapToInt(Line::received).sum(),
                lines.stream().mapToInt(Line::discrepancy).sum(),
                t.getCompletedAt(), t.getCompletedBy() != null ? t.getCompletedBy().getName() : null, lines);
    }

    private static Line line(StockTransferItem i) {
        int shipped = i.getShippedQuantity() == null ? 0 : i.getShippedQuantity();
        int received = i.getReceivedQuantity() == null ? 0 : i.getReceivedQuantity();
        int discrepancy = i.getDiscrepancyQuantity() == null ? Math.max(shipped - received, 0) : i.getDiscrepancyQuantity();
        return new Line(i.getProduct().getName(), i.getProduct().getSku(), i.getQuantity(), shipped, received, discrepancy);
    }
}
