package com.company.erp.transfer.dto;

import com.company.erp.transfer.StockTransfer;
import com.company.erp.user.User;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record TransferResponse(
        UUID id,
        String transferNumber,
        UUID sourceBranchId,
        String sourceBranchName,
        UUID destinationBranchId,
        String destinationBranchName,
        String status,
        String requestedByName,
        Instant requestedAt,
        String shippedByName,
        Instant shippedAt,
        String shipNote,
        String receivedByName,
        Instant receivedAt,
        String receiveNote,
        String senderConfirmedByName,
        Instant senderConfirmedAt,
        String confirmNote,
        String completedByName,
        Instant completedAt,
        String completeNote,
        String rejectionReason,
        /** True once COMPLETED: nothing about this transfer can change any more. */
        boolean locked,
        List<TransferItemResponse> items
) {
    private static String name(User u) {
        return u != null ? u.getName() : null;
    }

    public static TransferResponse from(StockTransfer t) {
        return new TransferResponse(
                t.getId(), t.getTransferNumber(),
                t.getSourceBranch().getId(), t.getSourceBranch().getName(),
                t.getDestinationBranch().getId(), t.getDestinationBranch().getName(),
                t.getStatus().name(),
                name(t.getRequestedBy()), t.getRequestedAt(),
                name(t.getShippedBy()), t.getShippedAt(), t.getShipNote(),
                name(t.getReceivedBy()), t.getReceivedAt(), t.getReceiveNote(),
                name(t.getSenderConfirmedBy()), t.getSenderConfirmedAt(), t.getConfirmNote(),
                name(t.getCompletedBy()), t.getCompletedAt(), t.getCompleteNote(),
                t.getRejectionReason(), t.isLocked(),
                t.getItems().stream().map(TransferItemResponse::from).toList());
    }
}
