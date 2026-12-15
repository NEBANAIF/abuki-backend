package com.company.erp.transfer;

import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ForbiddenException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.notification.NotificationService;
import com.company.erp.notification.NotificationType;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.security.BranchAccessService;
import com.company.erp.security.UserPrincipal;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.transfer.dto.CreateTransferRequest;
import com.company.erp.transfer.dto.ReceiveTransferRequest;
import com.company.erp.transfer.dto.RejectTransferRequest;
import com.company.erp.transfer.dto.ShipTransferRequest;
import com.company.erp.transfer.dto.TransferReportResponse;
import com.company.erp.transfer.dto.TransferResponse;
import com.company.erp.user.Permission;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The transfer workflow. Branch B (the destination) asks Branch A (the source) for stock:
 *
 *  REQUESTED --ship--> SHIPPED --receive--> RECEIVED --confirm--> SENDER_CONFIRMED --complete--> COMPLETED
 *
 *  - create:  Branch B (TRANSFER_REQUEST). No stock moves. Tells Branch A's shippers, plus the admins.
 *  - ship:    Branch A (TRANSFER_SHIP) records what it shipped. That quantity is FIFO-consumed from A (the same mechanism a
 *             sale uses; each batch consumed is kept as a StockTransferAllocation with its cost) and a TRANSFER_OUT stock
 *             history record is written. Tells Branch B's receivers, plus the admins.
 *  - receive: Branch B (TRANSFER_RECEIVE) records what actually arrived (never more than was shipped). That quantity is added
 *             to B as new batches at the EXACT cost of the batches it came from (TRANSFER_IN history); the discrepancy
 *             (shipped - received) is stored per product and never changed. Tells Branch A's confirmers, plus the admins.
 *  - confirm: Branch A (TRANSFER_CONFIRM) reviews the received quantity and discrepancy. Tells every admin.
 *  - complete: an admin (TRANSFER_ADMIN_APPROVE), from any branch. The transfer is COMPLETED and locked - here by the status
 *             checks and in the database by a trigger. Tells both branches' TRANSFER_VIEW users.
 * Stock moves only at ship and receive, once each: every step reads the transfer under a row lock and checks its status, so
 * a double click or a second user cannot deduct, receive or approve twice. While still REQUESTED, Branch A can reject and
 * Branch B can cancel. Who may call each step is enforced by permission in the controller and by branch here.
 * "Admins" are the active users holding TRANSFER_ADMIN_APPROVE (the Super Admin always does).
 */
@Service
@RequiredArgsConstructor
public class StockTransferService {

    private final StockTransferRepository stockTransferRepository;
    private final BranchRepository branchRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final BranchAccessService branchAccessService;
    private final StockMutationService stockMutationService;
    private final ProductBatchRepository productBatchRepository;
    private final NotificationService notificationService;

    // ------------------------------------------------------------------ 1. request

    /** Branch B asks Branch A for stock. The requesting (destination) branch is the one the caller works for. */
    @Transactional
    public TransferResponse create(CreateTransferRequest request) {
        if (request.sourceBranchId().equals(request.destinationBranchId())) {
            throw new BusinessRuleViolationException("Source and destination branch must be different");
        }
        branchAccessService.assertCanWriteToBranch(request.destinationBranchId());

        Branch source = findBranchOrThrow(request.sourceBranchId());
        Branch destination = findBranchOrThrow(request.destinationBranchId());
        User requester = currentUserEntity();

        StockTransfer transfer = new StockTransfer();
        transfer.setTransferNumber(generateTransferNumber());
        transfer.setSourceBranch(source);
        transfer.setDestinationBranch(destination);
        transfer.setStatus(TransferStatus.REQUESTED);
        transfer.setRequestedBy(requester);
        transfer.setRequestedAt(Instant.now());

        Set<UUID> seen = new HashSet<>();
        request.items().forEach(itemRequest -> {
            if (!seen.add(itemRequest.productId())) {
                throw new BusinessRuleViolationException("Each product can be on a transfer only once");
            }
            Product product = productRepository.findById(itemRequest.productId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Product", itemRequest.productId()));
            StockTransferItem item = new StockTransferItem();
            item.setProduct(product);
            item.setQuantity(itemRequest.quantity());
            transfer.addItem(item);
        });

        StockTransfer saved = stockTransferRepository.save(transfer);
        notify(saved, source, requester, "Transfer requested",
                saved.getTransferNumber() + ": " + destination.getName() + " asks " + source.getName() + " for "
                        + totalUnits(saved, false) + " unit(s). Open Transfers to ship it.",
                usersWith(source, Permission.TRANSFER_SHIP));
        return TransferResponse.from(saved);
    }

    // ------------------------------------------------------------------ 2. ship

    /** Branch A records what it shipped. This is the moment that stock leaves Branch A. */
    @Transactional
    public TransferResponse ship(UUID transferId, ShipTransferRequest request) {
        StockTransfer transfer = findForUpdate(transferId);
        requireStatus(transfer, TransferStatus.REQUESTED);
        branchAccessService.assertCanWriteToBranch(transfer.getSourceBranch().getId());

        Map<UUID, Integer> shipped = new HashMap<>();
        request.items().forEach(i -> shipped.put(i.itemId(), i.shippedQuantity()));
        int totalShipped = 0;
        for (StockTransferItem item : transfer.getItems()) {
            Integer quantity = shipped.get(item.getId());
            if (quantity == null) {
                throw new BusinessRuleViolationException("Enter the shipped quantity of " + item.getProduct().getName());
            }
            if (quantity > item.getQuantity()) {
                throw new BusinessRuleViolationException("You cannot ship more " + item.getProduct().getName()
                        + " than was requested (" + item.getQuantity() + ")");
            }
            totalShipped += quantity;
        }
        if (totalShipped <= 0) {
            throw new BusinessRuleViolationException("Ship at least one unit - or reject the request");
        }

        User shipper = currentUserEntity();
        for (StockTransferItem item : transfer.getItems()) {
            int quantity = shipped.get(item.getId());
            item.setShippedQuantity(quantity);
            if (quantity > 0) {
                var consumptions = stockMutationService.issueStock(
                        item.getProduct(), transfer.getSourceBranch(), quantity,
                        StockMovementType.TRANSFER_OUT, "Transfer " + transfer.getTransferNumber() + " shipped",
                        shipper, StockReferenceType.TRANSFER, transfer.getId());
                for (var consumption : consumptions) {
                    StockTransferAllocation allocation = new StockTransferAllocation();
                    allocation.setSourceBatch(productBatchRepository.getReferenceById(consumption.batchId()));
                    allocation.setQuantityAllocated(consumption.quantityConsumed());
                    allocation.setUnitCost(consumption.unitCost());
                    item.addAllocation(allocation);
                }
            }
        }

        transfer.setStatus(TransferStatus.SHIPPED);
        transfer.setShippedBy(shipper);
        transfer.setShippedAt(Instant.now());
        transfer.setShipNote(clean(request.note()));

        notify(transfer, transfer.getDestinationBranch(), shipper, "Transfer shipped",
                transfer.getTransferNumber() + ": " + transfer.getSourceBranch().getName() + " shipped " + totalShipped
                        + " unit(s) to " + transfer.getDestinationBranch().getName() + ". Open Transfers to count and receive them.",
                usersWith(transfer.getDestinationBranch(), Permission.TRANSFER_RECEIVE));
        return TransferResponse.from(transfer);
    }

    // ------------------------------------------------------------------ 3. receive and count

    /**
     * Branch B records what actually arrived. That quantity (never more than was shipped) is added to its stock at the
     * cost of the batches it came from; the discrepancy is recorded and never changes.
     */
    @Transactional
    public TransferResponse receive(UUID transferId, ReceiveTransferRequest request) {
        StockTransfer transfer = findForUpdate(transferId);
        requireStatus(transfer, TransferStatus.SHIPPED);
        branchAccessService.assertCanWriteToBranch(transfer.getDestinationBranch().getId());

        Map<UUID, Integer> counted = new HashMap<>();
        request.items().forEach(i -> counted.put(i.itemId(), i.receivedQuantity()));
        for (StockTransferItem item : transfer.getItems()) {
            Integer quantity = counted.get(item.getId());
            int shipped = item.getShippedQuantity() == null ? 0 : item.getShippedQuantity();
            if (quantity == null) {
                throw new BusinessRuleViolationException("Enter the received quantity of " + item.getProduct().getName());
            }
            if (quantity > shipped) {
                throw new BusinessRuleViolationException("You cannot receive more " + item.getProduct().getName()
                        + " than was shipped (" + shipped + ")");
            }
        }

        User receiver = currentUserEntity();
        int totalReceived = 0;
        int totalDiscrepancy = 0;
        for (StockTransferItem item : transfer.getItems()) {
            int shipped = item.getShippedQuantity() == null ? 0 : item.getShippedQuantity();
            int received = counted.get(item.getId());

            // The units that arrived are taken from the shipped batches in order, each at its own cost.
            int toAdd = received;
            for (StockTransferAllocation allocation : item.getAllocations()) {
                if (toAdd <= 0) {
                    break;
                }
                int portion = Math.min(toAdd, allocation.getQuantityAllocated());
                stockMutationService.receiveStock(
                        item.getProduct(), transfer.getDestinationBranch(), portion, allocation.getUnitCost(),
                        LocalDate.now(), StockMovementType.TRANSFER_IN,
                        "Transfer " + transfer.getTransferNumber() + " received", receiver,
                        StockReferenceType.TRANSFER, transfer.getId());
                toAdd -= portion;
            }

            item.setReceivedQuantity(received);
            item.setDiscrepancyQuantity(shipped - received);
            totalReceived += received;
            totalDiscrepancy += shipped - received;
        }

        transfer.setStatus(TransferStatus.RECEIVED);
        transfer.setReceivedBy(receiver);
        transfer.setReceivedAt(Instant.now());
        transfer.setReceiveNote(clean(request.note()));

        notify(transfer, transfer.getSourceBranch(), receiver, "Transfer received",
                transfer.getTransferNumber() + ": " + transfer.getDestinationBranch().getName() + " received " + totalReceived
                        + " unit(s)" + (totalDiscrepancy > 0 ? " - " + totalDiscrepancy + " unit(s) short" : " - no difference")
                        + ". Open Transfers to review and confirm.",
                usersWith(transfer.getSourceBranch(), Permission.TRANSFER_CONFIRM));
        return TransferResponse.from(transfer);
    }

    // ------------------------------------------------------------------ 4. sender confirms

    /** Branch A reviews the received quantity and the discrepancy, and confirms. */
    @Transactional
    public TransferResponse confirm(UUID transferId, String note) {
        StockTransfer transfer = findForUpdate(transferId);
        requireStatus(transfer, TransferStatus.RECEIVED);
        branchAccessService.assertCanWriteToBranch(transfer.getSourceBranch().getId());

        User confirmer = currentUserEntity();
        transfer.setStatus(TransferStatus.SENDER_CONFIRMED);
        transfer.setSenderConfirmedBy(confirmer);
        transfer.setSenderConfirmedAt(Instant.now());
        transfer.setConfirmNote(clean(note));

        notifyAdmins(transfer, confirmer);
        return TransferResponse.from(transfer);
    }

    // ------------------------------------------------------------------ 5. admin completes

    /** An admin approves, from any branch. The transfer is COMPLETED and locked for good. */
    @Transactional
    public TransferResponse complete(UUID transferId, String note) {
        StockTransfer transfer = findForUpdate(transferId);
        requireStatus(transfer, TransferStatus.SENDER_CONFIRMED);

        User admin = currentUserEntity();
        transfer.setStatus(TransferStatus.COMPLETED);
        transfer.setCompletedBy(admin);
        transfer.setCompletedAt(Instant.now());
        transfer.setCompleteNote(clean(note));

        TransferReportResponse report = TransferReportResponse.from(transfer);
        // everyone who may view transfers in either branch - the admins only if they work there (no extra admin copy here)
        Set<UUID> viewers = new HashSet<>(branchUsersWith(transfer.getSourceBranch(), Permission.TRANSFER_VIEW));
        viewers.addAll(branchUsersWith(transfer.getDestinationBranch(), Permission.TRANSFER_VIEW));
        notify(transfer, transfer.getSourceBranch(), admin, "Transfer completed",
                transfer.getTransferNumber() + " (" + transfer.getSourceBranch().getName() + " to "
                        + transfer.getDestinationBranch().getName() + ") is completed: requested " + report.requestedQuantity()
                        + ", shipped " + report.shippedQuantity() + ", received " + report.receivedQuantity()
                        + ", difference " + report.discrepancyQuantity() + ".",
                viewers);
        return TransferResponse.from(transfer);
    }

    // ------------------------------------------------------------------ cut short (only while REQUESTED)

    /** Branch A refuses the request. Nothing has moved. */
    @Transactional
    public TransferResponse reject(UUID transferId, RejectTransferRequest request) {
        StockTransfer transfer = findForUpdate(transferId);
        requireStatus(transfer, TransferStatus.REQUESTED);
        branchAccessService.assertCanWriteToBranch(transfer.getSourceBranch().getId());

        transfer.setStatus(TransferStatus.REJECTED);
        transfer.setRejectionReason(request.reason());
        return TransferResponse.from(transfer);
    }

    /** Branch B withdraws the request. Nothing has moved. */
    @Transactional
    public TransferResponse cancel(UUID transferId) {
        StockTransfer transfer = findForUpdate(transferId);
        requireStatus(transfer, TransferStatus.REQUESTED);
        branchAccessService.assertCanWriteToBranch(transfer.getDestinationBranch().getId());

        transfer.setStatus(TransferStatus.CANCELLED);
        return TransferResponse.from(transfer);
    }

    // ------------------------------------------------------------------ report

    /** The short report: requested / shipped / received / discrepancy per product and in total, branches, final status. */
    @Transactional(readOnly = true)
    public TransferReportResponse report(UUID id) {
        StockTransfer transfer = findOrThrow(id);
        if (!branchAccessService.canReadEitherBranch(
                transfer.getSourceBranch().getId(), transfer.getDestinationBranch().getId())) {
            throw ForbiddenException.branchAccessDenied(transfer.getSourceBranch().getId());
        }
        return TransferReportResponse.from(transfer);
    }

    // ------------------------------------------------------------------ notifications

    private void notifyAdmins(StockTransfer transfer, User actor) {
        notify(transfer, transfer.getSourceBranch(), actor, "Transfer waiting for approval",
                transfer.getTransferNumber() + " (" + transfer.getSourceBranch().getName() + " to "
                        + transfer.getDestinationBranch().getName() + ") was confirmed by the sender. Open Transfers to approve it.",
                admins());
    }

    /** Tells the given users, plus the admins when the caller asks for it by including them (see usersWith). */
    private void notify(StockTransfer transfer, Branch branch, User actor, String title, String message, Set<UUID> recipients) {
        notificationService.recordForUsers(NotificationType.STOCK_CHANGE, title, message, branch, actor,
                NotificationService.STOCK_TRANSFER, transfer.getId(), recipients);
    }

    /**
     * Active users who work at the branch and hold the permission, plus the admins. (An admin who is also in the branch is
     * counted once - the set holds each person a single time.)
     */
    private Set<UUID> usersWith(Branch branch, Permission permission) {
        Set<UUID> ids = new HashSet<>(admins());
        ids.addAll(branchUsersWith(branch, permission));
        return ids;
    }

    /** Active users who work at the branch and hold the permission. */
    private Set<UUID> branchUsersWith(Branch branch, Permission permission) {
        Set<UUID> ids = new HashSet<>();
        for (User u : userRepository.findByActiveTrue()) {
            if (u.getBranch() != null && u.getBranch().getId().equals(branch.getId())
                    && new UserPrincipal(u).hasPermission(permission)) {
                ids.add(u.getId());
            }
        }
        return ids;
    }

    /** Active users who may approve transfers, whichever branch they work at (the Super Admin always may). */
    private Set<UUID> admins() {
        Set<UUID> ids = new HashSet<>();
        for (User u : userRepository.findByActiveTrue()) {
            if (new UserPrincipal(u).hasPermission(Permission.TRANSFER_ADMIN_APPROVE)) {
                ids.add(u.getId());
            }
        }
        return ids;
    }

    private static int totalUnits(StockTransfer transfer, boolean shipped) {
        return transfer.getItems().stream()
                .mapToInt(i -> shipped && i.getShippedQuantity() != null ? i.getShippedQuantity() : i.getQuantity()).sum();
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public com.company.erp.common.dto.PageResponse<com.company.erp.transfer.dto.TransferSummaryResponse> search(
            BranchAccessService.BranchScope scope, UUID specificBranchId, TransferStatus status, String search,
            org.springframework.data.domain.Pageable pageable) {
        return search(scope, specificBranchId, status, search, null, pageable);
    }

    @Transactional(readOnly = true)
    public com.company.erp.common.dto.PageResponse<com.company.erp.transfer.dto.TransferSummaryResponse> search(
            BranchAccessService.BranchScope scope, UUID specificBranchId, TransferStatus status, String search,
            UUID productId, org.springframework.data.domain.Pageable pageable) {
        return search(scope, specificBranchId, status, search, productId, null, null, pageable);
    }

    @Transactional(readOnly = true)
    public com.company.erp.common.dto.PageResponse<com.company.erp.transfer.dto.TransferSummaryResponse> search(
            BranchAccessService.BranchScope scope, UUID specificBranchId, TransferStatus status, String search,
            UUID productId, java.time.Instant from, java.time.Instant to,
            org.springframework.data.domain.Pageable pageable) {
        var branchIds = branchAccessService.resolveReadableBranchIds(scope, specificBranchId);
        var found = stockTransferRepository.search(branchIds, status, search, productId, from, to, pageable);
        return com.company.erp.common.dto.PageResponse.of(
                found.map(com.company.erp.transfer.dto.TransferSummaryResponse::from));
    }

    @Transactional(readOnly = true)
    public TransferResponse get(UUID id) {
        StockTransfer transfer = findOrThrow(id);
        if (!branchAccessService.canReadEitherBranch(
                transfer.getSourceBranch().getId(), transfer.getDestinationBranch().getId())) {
            throw ForbiddenException.branchAccessDenied(transfer.getSourceBranch().getId());
        }
        return TransferResponse.from(transfer);
    }

    private void requireStatus(StockTransfer transfer, TransferStatus expected) {
        if (transfer.getStatus() != expected) {
            throw new BusinessRuleViolationException(
                    "Transfer " + transfer.getTransferNumber() + " is " + transfer.getStatus() +
                            ", expected " + expected);
        }
    }

    private User currentUserEntity() {
        return userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
    }

    private Branch findBranchOrThrow(UUID branchId) {
        return branchRepository.findById(branchId)
                .orElseThrow(() -> ResourceNotFoundException.of("Branch", branchId));
    }

    /** The transfer, locked for this transaction - used by every step that changes it. */
    private StockTransfer findForUpdate(UUID id) {
        return stockTransferRepository.findByIdForUpdate(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Transfer", id));
    }

    private static String clean(String note) {
        return note == null || note.isBlank() ? null : note.trim();
    }

    private StockTransfer findOrThrow(UUID id) {
        return stockTransferRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Transfer", id));
    }

    private String generateTransferNumber() {
        String stamp = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String candidate;
        do {
            int suffix = ThreadLocalRandom.current().nextInt(1000, 9999);
            candidate = "TRF-" + stamp + "-" + suffix;
        } while (stockTransferRepository.existsByTransferNumber(candidate));
        return candidate;
    }
}
