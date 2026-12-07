package com.company.erp.warehouse;

import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.branch.BranchType;
import com.company.erp.common.dto.PageResponse;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.inventory.Inventory;
import com.company.erp.inventory.InventoryRepository;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.notification.NotificationService;
import com.company.erp.notification.NotificationType;
import com.company.erp.notification.ReviewStatus;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.productbranch.ProductBranchAvailabilityService;
import com.company.erp.security.BranchAccessService;
import com.company.erp.security.ContentAccess;
import com.company.erp.user.Permission;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import com.company.erp.warehouse.dto.WarehouseEntryResponse;
import com.company.erp.warehouse.dto.WarehouseMovementRequest;
import com.company.erp.warehouse.dto.WarehouseProductResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What the warehouse operator does: record stock received and stock given out - quantities only. Recording only
 * raises a REQUEST: nothing the operator records moves stock until the admin acts on it.
 * <ul>
 *   <li>Received: the operator records quantities only (no cost). When the admin approves, the admin gives the cost per
 *       unit; a new batch is created at that cost and the units go on the shelf. Until then the shelf is untouched;
 *       if the admin rejects it, it never is.</li>
 *   <li>Given out: when the admin approves, nothing moves either - the admin is sent on to settle it
 *       ({@link WarehouseSettlementService}), where customer, price and payment are filled in. The units leave the shelf
 *       (first-in-first-out) only as each sale is made.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class WarehouseService {

    static final int MAX_PAGE_SIZE = 100;

    private final WarehouseEntryRepository entryRepository;
    private final BranchRepository branchRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final InventoryRepository inventoryRepository;
    private final StockMutationService stockMutationService;
    private final BranchAccessService branchAccessService;
    private final ProductBranchAvailabilityService productBranchAvailabilityService;
    private final NotificationService notificationService;
    private final ContentAccess contentAccess;

    // ------------------------------------------------------------------ the operator's product list

    /** Products available at the warehouse with the units on the shelf. Search by name or SKU. */
    @Transactional(readOnly = true)
    public PageResponse<WarehouseProductResponse> products(UUID requestedBranchId, String search, int page, int size) {
        UUID branchId = resolveBranch(requestedBranchId);
        Set<UUID> allowed = productBranchAvailabilityService.allowedProductIds(branchId);
        Page<Product> products = productRepository.search(true, search, allowed, PageRequest.of(
                Math.max(page, 0), clamp(size),
                Sort.by(Sort.Order.asc("name").ignoreCase(), Sort.Order.asc("id"))));

        List<UUID> ids = products.getContent().stream().map(Product::getId).toList();
        Map<UUID, Integer> onShelf = new HashMap<>();
        if (!ids.isEmpty()) {
            for (Inventory inv : inventoryRepository.findByBranchIdInAndProductIdIn(List.of(branchId), ids)) {
                onShelf.put(inv.getProduct().getId(), inv.getQuantity());
            }
        }
        return PageResponse.of(products.map(p -> new WarehouseProductResponse(
                p.getId(), p.getName(), p.getSku(), p.getUnit(), onShelf.getOrDefault(p.getId(), 0))));
    }

    // ------------------------------------------------------------------ recording

    /** Records "N units came in". Stock does NOT change - this is a request the admin must approve. */
    @Transactional
    public WarehouseEntryResponse receive(WarehouseMovementRequest request) {
        Movement m = prepare(request, WarehouseEntryType.RECEIVE);
        notificationService.record(NotificationType.STOCK_CHANGE, "Warehouse stock waiting for approval",
                describe(m.entry, "Receive"), m.branch, m.user, NotificationService.WAREHOUSE_RECEIVE, m.entry.getId());
        return WarehouseEntryResponse.from(m.entry);
    }

    /** Records "N units were given out". Stock does NOT change - the admin approves it, then settles it into sales. */
    @Transactional
    public WarehouseEntryResponse issue(WarehouseMovementRequest request) {
        Movement m = prepare(request, WarehouseEntryType.ISSUE);
        int available = inventoryRepository.findByProductIdAndBranchId(m.product.getId(), m.branch.getId())
                .map(Inventory::getAvailableQuantity).orElse(0);
        if (available < request.quantity()) {
            // Early feedback only: nothing is reserved or taken, and it is checked again when the sale is made.
            throw new BusinessRuleViolationException("Only " + available + " of " + m.product.getName() + " on the shelf");
        }
        notificationService.record(NotificationType.STOCK_CHANGE, "Warehouse give-out waiting for approval",
                describe(m.entry, "Give out"), m.branch, m.user, NotificationService.WAREHOUSE_ENTRY, m.entry.getId());
        return WarehouseEntryResponse.from(m.entry);
    }

    // ------------------------------------------------------------------ approve / reject

    /**
     * The admin accepts a request.
     * RECEIVE: this is the moment the stock goes up (through StockMutationService, like every stock change).
     * ISSUE: the request becomes settle-able; stock still does not move - it leaves the shelf as each sale is made.
     * A give-out recorded before approval existed already took its stock and is already approved: approving it again
     * simply lets the caller continue to the settle step.
     */
    @Transactional
    public WarehouseEntryResponse approve(UUID id) {
        return approve(id, null);
    }

    /**
     * costPrice is the cost per unit for received stock: the operator does not enter one, so the approver gives it here
     * and must be someone who may see and set costs. It is not used for a give-out.
     */
    @Transactional
    public WarehouseEntryResponse approve(UUID id, BigDecimal costPrice) {
        WarehouseEntry entry = findForReview(id);
        User admin = userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();

        if (entry.getStatus() == WarehouseEntryStatus.APPROVED && entry.getEntryType() == WarehouseEntryType.ISSUE
                && entry.getUnsettledQuantity() > 0) {
            return WarehouseEntryResponse.from(entry);
        }
        requirePending(entry);

        if (entry.getEntryType() == WarehouseEntryType.RECEIVE) {
            if (!contentAccess.can(Permission.VIEW_COSTS)) {
                throw new BusinessRuleViolationException(
                        "Approving received stock sets its cost - someone with cost access must approve it");
            }
            if (costPrice == null) {
                throw new BusinessRuleViolationException("Enter the cost per unit to approve this stock");
            }
            if (costPrice.signum() < 0) {
                throw new BusinessRuleViolationException("The cost cannot be negative");
            }
            stockMutationService.receiveStock(entry.getProduct(), entry.getBranch(), entry.getQuantity(), costPrice,
                    LocalDate.ofInstant(entry.getCreatedAt(), ZoneId.systemDefault()),
                    StockMovementType.WAREHOUSE_RECEIPT,
                    reason("Warehouse received", null, entry.getNote(), admin),
                    entry.getCreatedBy(), StockReferenceType.WAREHOUSE_ENTRY, entry.getId());
        } else {
            // Read-only sanity check so the admin is not sent to settle stock that is not there; nothing is taken.
            int available = inventoryRepository.findByProductIdAndBranchId(entry.getProduct().getId(), entry.getBranch().getId())
                    .map(Inventory::getAvailableQuantity).orElse(0);
            if (available < entry.getQuantity()) {
                throw new BusinessRuleViolationException("Only " + available + " of " + entry.getProduct().getName()
                        + " is on the shelf now, but " + entry.getQuantity() + " were given out");
            }
            entry.setUnsettledQuantity(entry.getQuantity());
        }

        markReviewed(entry, WarehouseEntryStatus.APPROVED, admin);
        notificationService.resolveWarehouseEntry(entry.getId(), ReviewStatus.APPROVED, admin);
        return WarehouseEntryResponse.from(entry);
    }

    /** The admin discards a request. It never moved stock and now never will. */
    @Transactional
    public WarehouseEntryResponse reject(UUID id) {
        WarehouseEntry entry = findForReview(id);
        requirePending(entry);
        User admin = userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
        entry.setUnsettledQuantity(0);
        markReviewed(entry, WarehouseEntryStatus.REJECTED, admin);
        notificationService.resolveWarehouseEntry(entry.getId(), ReviewStatus.REJECTED, admin);
        return WarehouseEntryResponse.from(entry);
    }

    private WarehouseEntry findForReview(UUID id) {
        WarehouseEntry entry = entryRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Warehouse entry", id));
        branchAccessService.assertCanWriteToBranch(entry.getBranch().getId());
        return entry;
    }

    private static void requirePending(WarehouseEntry entry) {
        if (entry.getStatus() != WarehouseEntryStatus.PENDING) {
            throw new BusinessRuleViolationException("This request was already " + entry.getStatus().name().toLowerCase());
        }
    }

    private void markReviewed(WarehouseEntry entry, WarehouseEntryStatus status, User admin) {
        entry.setStatus(status);
        entry.setReviewedBy(admin);
        entry.setReviewedAt(Instant.now());
        entryRepository.save(entry);
    }

    // ------------------------------------------------------------------ the log

    /**
     * The log, newest first. {@code settlement}: null/"ALL" everything, "OPEN" given-out entries with units still to
     * settle, "SETTLED" given-out entries that are fully done.
     */
    @Transactional(readOnly = true)
    public PageResponse<WarehouseEntryResponse> entries(BranchAccessService.BranchScope scope, UUID branchId,
                                                        WarehouseEntryType type, String settlement, String search,
                                                        LocalDate from, LocalDate to, int page, int size) {
        // Only warehouse branches have a warehouse log: a store branch (even one picked in the admin's branch filter) has none.
        List<UUID> branchIds = branchRepository.findAllById(branchAccessService.resolveReadableBranchIds(scope, branchId))
                .stream().filter(b -> b.getType() == BranchType.WAREHOUSE).map(Branch::getId).toList();
        Boolean open = "OPEN".equalsIgnoreCase(settlement) ? Boolean.TRUE
                : "SETTLED".equalsIgnoreCase(settlement) ? Boolean.FALSE : null;
        ZoneId zone = ZoneId.systemDefault();
        Instant fromInstant = from != null ? from.atStartOfDay(zone).toInstant() : null;
        Instant toInstant = to != null ? to.plusDays(1).atStartOfDay(zone).toInstant() : null;
        Page<WarehouseEntry> result = entryRepository.search(branchIds, type, open, search, fromInstant, toInstant,
                PageRequest.of(Math.max(page, 0), clamp(size)));
        return PageResponse.of(result.map(WarehouseEntryResponse::from));
    }

    // ------------------------------------------------------------------ helpers

    private record Movement(WarehouseEntry entry, Product product, Branch branch, User user) { }

    /** Validates the request and saves the (still empty) entry so its id can be written to the stock ledger. */
    private Movement prepare(WarehouseMovementRequest request, WarehouseEntryType type) {
        UUID branchId = resolveBranch(request.branchId());
        Branch branch = branchRepository.findById(branchId)
                .orElseThrow(() -> ResourceNotFoundException.of("Branch", branchId));
        Product product = productRepository.findById(request.productId())
                .orElseThrow(() -> ResourceNotFoundException.of("Product", request.productId()));
        if (!productBranchAvailabilityService.allowedProductIds(branchId).contains(product.getId())) {
            throw new BusinessRuleViolationException("That product is not available at this warehouse");
        }
        User user = userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();

        WarehouseEntry entry = new WarehouseEntry();
        entry.setEntryType(type);
        entry.setBranch(branch);
        entry.setProduct(product);
        entry.setQuantity(request.quantity());
        entry.setUnsettledQuantity(0);   // becomes the full quantity only when the admin approves a give-out
        entry.setStatus(WarehouseEntryStatus.PENDING);
        entry.setNote(request.note() == null || request.note().isBlank() ? null : request.note().trim());
        entry.setRecipientName(type == WarehouseEntryType.ISSUE ? clean(request.name()) : null);
        entry.setCreatedBy(user);
        entry = entryRepository.save(entry);
        return new Movement(entry, product, branch, user);
    }

    /** The operator works on his own warehouse; a user not tied to one (Super Admin) names it. */
    private UUID resolveBranch(UUID requested) {
        UUID id = requested != null ? requested : branchAccessService.currentUser().getBranchId();
        if (id == null) {
            throw new BusinessRuleViolationException("Choose a warehouse first");
        }
        branchAccessService.assertCanWriteToBranch(id);
        Branch branch = branchRepository.findById(id).orElseThrow(() -> ResourceNotFoundException.of("Branch", id));
        if (branch.getType() != BranchType.WAREHOUSE) {
            throw new BusinessRuleViolationException("The Warehouse page is only for warehouse branches");
        }
        return id;
    }

    /** One log line (the notification's "settle" button opens this entry). */
    @Transactional(readOnly = true)
    public WarehouseEntryResponse getEntry(UUID id) {
        WarehouseEntry entry = entryRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Warehouse entry", id));
        UUID branchId = entry.getBranch().getId();
        if (!branchAccessService.canReadEitherBranch(branchId, branchId)) {
            throw new com.company.erp.common.exception.ForbiddenException("You do not have access to this branch");
        }
        return WarehouseEntryResponse.from(entry);
    }

    private static String clean(String text) {
        return text == null || text.isBlank() ? null : text.trim().replaceAll("\\s+", " ");
    }

    private static String reason(String label, String name, String note, User approver) {
        String head = name == null ? label : label + " to " + name;
        String text = note == null || note.isBlank() ? head : head + " — " + note.trim();
        text += " (approved by " + approver.getName() + ")";
        return text.length() > 250 ? text.substring(0, 250) : text;
    }

    /** The text of the request notification, e.g. "Receive 5 carton of Soap at Main Warehouse — truck 7". */
    private static String describe(WarehouseEntry e, String verb) {
        String unit = e.getProduct().getUnit() == null || e.getProduct().getUnit().isBlank() ? "" : " " + e.getProduct().getUnit();
        String who = e.getRecipientName() == null ? "" : " to " + e.getRecipientName();
        return verb + " " + e.getQuantity() + unit + " of " + e.getProduct().getName() + who
                + " at " + e.getBranch().getName() + (e.getNote() == null ? "" : " — " + e.getNote());
    }

    private static int clamp(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }
}
