package com.company.erp.transfer;

import com.company.erp.branch.Branch;
import com.company.erp.common.audit.BaseEntity;
import com.company.erp.user.User;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A branch-to-branch stock move: Branch B (destinationBranch) asks Branch A (sourceBranch) for stock.
 * REQUESTED -> SHIPPED -> RECEIVED -> SENDER_CONFIRMED -> COMPLETED (see TransferStatus). Stock moves exactly twice:
 * out of the source when it SHIPS (what it shipped) and into the destination when it is RECEIVED (what was counted);
 * the difference is kept as the discrepancy. COMPLETED transfers are locked, by the service and by the database.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "stock_transfers")
public class StockTransfer extends BaseEntity {

    @Column(name = "transfer_number", nullable = false, unique = true)
    private String transferNumber;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_branch_id", nullable = false)
    private Branch sourceBranch;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "destination_branch_id", nullable = false)
    private Branch destinationBranch;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransferStatus status = TransferStatus.REQUESTED;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by", nullable = false)
    private User requestedBy;

    @Column(name = "requested_at", nullable = false)
    private Instant requestedAt;

    /** The sending branch's user who shipped. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shipped_by")
    private User shippedBy;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    @Column(name = "ship_note", length = 400)
    private String shipNote;

    /** The receiving branch's user who counted what arrived. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "received_by")
    private User receivedBy;

    @Column(name = "received_at")
    private Instant receivedAt;

    @Column(name = "receive_note", length = 400)
    private String receiveNote;

    /** The sending branch's user who reviewed the received quantity and discrepancy. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sender_confirmed_by")
    private User senderConfirmedBy;

    @Column(name = "sender_confirmed_at")
    private Instant senderConfirmedAt;

    @Column(name = "confirm_note", length = 400)
    private String confirmNote;

    /** The admin who gave the final approval. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "completed_by")
    private User completedBy;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "complete_note", length = 400)
    private String completeNote;

    /** Populated on REJECTED - explains why the source branch declined the request. */
    private String rejectionReason;

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id ASC")
    private List<StockTransferItem> items = new ArrayList<>();

    public void addItem(StockTransferItem item) {
        item.setTransfer(this);
        items.add(item);
    }

    /** A completed transfer can never be changed or processed again. */
    public boolean isLocked() {
        return status == TransferStatus.COMPLETED;
    }
}
