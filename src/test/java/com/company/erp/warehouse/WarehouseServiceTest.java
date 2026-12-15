package com.company.erp.warehouse;

import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.branch.BranchType;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.inventory.Inventory;
import com.company.erp.inventory.InventoryRepository;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.notification.NotificationService;
import com.company.erp.notification.ReviewStatus;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.productbranch.ProductBranchAvailabilityService;
import com.company.erp.security.BranchAccessService;
import com.company.erp.security.UserPrincipal;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.user.Role;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import com.company.erp.warehouse.dto.WarehouseMovementRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Nothing the warehouse operator records moves stock until the admin approves it (and a give-out only once settled). */
@ExtendWith(MockitoExtension.class)
class WarehouseServiceTest {

    @Mock private WarehouseEntryRepository entryRepository;
    @Mock private BranchRepository branchRepository;
    @Mock private ProductRepository productRepository;
    @Mock private UserRepository userRepository;
    @Mock private InventoryRepository inventoryRepository;
    @Mock private StockMutationService stockMutationService;
    @Mock private BranchAccessService branchAccessService;
    @Mock private ProductBranchAvailabilityService productBranchAvailabilityService;
    @Mock private NotificationService notificationService;
    @Mock private com.company.erp.security.ContentAccess contentAccess;

    private WarehouseService service;
    private Product product;
    private Branch branch;
    private User admin;

    @BeforeEach
    void setUp() {
        service = new WarehouseService(entryRepository, branchRepository, productRepository, userRepository,
                inventoryRepository, stockMutationService, branchAccessService, productBranchAvailabilityService,
                notificationService, contentAccess);

        product = new Product();
        product.setName("Soap");
        product.setUnit("carton");
        product.setId(UUID.randomUUID());
        branch = new Branch();
        branch.setName("Main Warehouse");
        branch.setType(BranchType.WAREHOUSE);
        branch.setId(UUID.randomUUID());
        admin = new User();
        admin.setName("Admin");
        admin.setRole(Role.SUPER_ADMIN);
        admin.setId(UUID.randomUUID());

        lenient().when(contentAccess.can(com.company.erp.user.Permission.VIEW_COSTS)).thenReturn(true);
        lenient().when(branchAccessService.currentUser()).thenReturn(new UserPrincipal(admin));
        lenient().when(userRepository.findById(admin.getId())).thenReturn(Optional.of(admin));
        lenient().when(productRepository.findById(product.getId())).thenReturn(Optional.of(product));
        lenient().when(branchRepository.findById(branch.getId())).thenReturn(Optional.of(branch));
        lenient().when(productBranchAvailabilityService.allowedProductIds(branch.getId())).thenReturn(Set.of(product.getId()));
        lenient().when(entryRepository.save(any(WarehouseEntry.class))).thenAnswer(inv -> {
            WarehouseEntry e = inv.getArgument(0);
            if (e.getId() == null) {
                e.setId(UUID.randomUUID());
                e.setCreatedAt(Instant.now());
            }
            return e;
        });
    }

    private WarehouseMovementRequest request(int quantity) {
        return new WarehouseMovementRequest(branch.getId(), product.getId(), quantity, "truck 7", null);
    }

    private void shelf(int available) {
        Inventory inventory = mock(Inventory.class);
        lenient().when(inventory.getAvailableQuantity()).thenReturn(available);
        lenient().when(inventoryRepository.findByProductIdAndBranchId(product.getId(), branch.getId()))
                .thenReturn(Optional.of(inventory));
    }

    private WarehouseEntry pending(WarehouseEntryType type, int quantity) {
        WarehouseEntry e = new WarehouseEntry();
        e.setId(UUID.randomUUID());
        e.setCreatedAt(Instant.now());
        e.setEntryType(type);
        e.setBranch(branch);
        e.setProduct(product);
        e.setQuantity(quantity);
        e.setUnsettledQuantity(0);
        e.setCreatedBy(admin);
        e.setStatus(WarehouseEntryStatus.PENDING);
        when(entryRepository.findById(e.getId())).thenReturn(Optional.of(e));
        return e;
    }

    // ------------------------------------------------------------------ recording only raises a request

    @Test
    void aReceiptMovesNoStockUntilItIsApproved() {
        var response = service.receive(request(5));

        assertThat(response.status()).isEqualTo("PENDING");
        verifyNoInteractions(stockMutationService);
        verify(notificationService).record(any(), eq("Warehouse stock waiting for approval"),
                eq("Receive 5 carton of Soap at Main Warehouse — truck 7"), eq(branch), any(),
                eq(NotificationService.WAREHOUSE_RECEIVE), any());
    }

    @Test
    void aGiveOutMovesNoStockWhenRecorded() {
        shelf(10);

        var response = service.issue(request(4));

        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.unsettledQuantity()).isZero();   // nothing can be settled before it is approved
        verifyNoInteractions(stockMutationService);
        verify(notificationService).record(any(), eq("Warehouse give-out waiting for approval"), any(), eq(branch), any(),
                eq(NotificationService.WAREHOUSE_ENTRY), any());
    }

    @Test
    void aGiveOutOfMoreThanIsOnTheShelfIsRefusedAndRecordsNothing() {
        shelf(3);

        assertThatThrownBy(() -> service.issue(request(4)))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("Only 3");
        verifyNoInteractions(stockMutationService);
        verifyNoInteractions(notificationService);
    }

    // ------------------------------------------------------------------ approve

    @Test
    void approvingAReceiptAddsTheStockAtTheCostTheApproverGives() {
        WarehouseEntry entry = pending(WarehouseEntryType.RECEIVE, 5);
        entry.setNote("truck 7");

        var response = service.approve(entry.getId(), new BigDecimal("42.50"));

        assertThat(response.status()).isEqualTo("RECEIVED");
        verify(stockMutationService).receiveStock(eq(product), eq(branch), eq(5), eq(new BigDecimal("42.50")),
                eq(LocalDate.ofInstant(entry.getCreatedAt(), ZoneId.systemDefault())),
                eq(StockMovementType.WAREHOUSE_RECEIPT), eq("Warehouse received — truck 7 (approved by Admin)"),
                eq(admin), eq(StockReferenceType.WAREHOUSE_ENTRY), eq(entry.getId()));
        verify(notificationService).resolveWarehouseEntry(entry.getId(), ReviewStatus.APPROVED, admin);
    }

    @Test
    void aReceiptCannotBeApprovedWithoutACost() {
        WarehouseEntry entry = pending(WarehouseEntryType.RECEIVE, 5);

        assertThatThrownBy(() -> service.approve(entry.getId()))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("Enter the cost");
        assertThat(entry.getStatus()).isEqualTo(WarehouseEntryStatus.PENDING);
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void anApproverWhoCannotSeeCostsCannotApproveAReceipt() {
        when(contentAccess.can(com.company.erp.user.Permission.VIEW_COSTS)).thenReturn(false);
        WarehouseEntry entry = pending(WarehouseEntryType.RECEIVE, 5);

        assertThatThrownBy(() -> service.approve(entry.getId(), new BigDecimal("42.50")))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("cost access");
        assertThat(entry.getStatus()).isEqualTo(WarehouseEntryStatus.PENDING);
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void approvingAGiveOutNeedsNoCost() {
        shelf(10);
        WarehouseEntry entry = pending(WarehouseEntryType.ISSUE, 4);

        assertThat(service.approve(entry.getId()).status()).isEqualTo("OPEN");
    }

    @Test
    void approvingAGiveOutOpensItForSettlementButStillMovesNoStock() {
        shelf(10);
        WarehouseEntry entry = pending(WarehouseEntryType.ISSUE, 4);

        var response = service.approve(entry.getId());

        assertThat(response.status()).isEqualTo("OPEN");
        assertThat(response.unsettledQuantity()).isEqualTo(4);
        verifyNoInteractions(stockMutationService);   // stock leaves only as each sale is settled
        verify(notificationService).resolveWarehouseEntry(entry.getId(), ReviewStatus.APPROVED, admin);
    }

    @Test
    void aGiveOutCannotBeApprovedIfTheShelfNoLongerHoldsIt() {
        shelf(2);
        WarehouseEntry entry = pending(WarehouseEntryType.ISSUE, 4);

        assertThatThrownBy(() -> service.approve(entry.getId())).isInstanceOf(BusinessRuleViolationException.class);

        assertThat(entry.getStatus()).isEqualTo(WarehouseEntryStatus.PENDING);
        assertThat(entry.getUnsettledQuantity()).isZero();
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void aReceiptCannotBeApprovedTwiceSoItsStockIsNeverAddedTwice() {
        WarehouseEntry entry = pending(WarehouseEntryType.RECEIVE, 5);
        service.approve(entry.getId(), new BigDecimal("10"));

        assertThatThrownBy(() -> service.approve(entry.getId(), new BigDecimal("10")))
                .isInstanceOf(BusinessRuleViolationException.class)
                .hasMessageContaining("already approved");
        verify(stockMutationService).receiveStock(any(), any(), eq(5), any(), any(), any(), any(), any(), any(), any());
    }

    // ------------------------------------------------------------------ reject

    @Test
    void aRejectedRequestNeverMovesStockAndCannotBeApprovedAfterwards() {
        WarehouseEntry receipt = pending(WarehouseEntryType.RECEIVE, 5);
        WarehouseEntry giveOut = pending(WarehouseEntryType.ISSUE, 4);

        assertThat(service.reject(receipt.getId()).status()).isEqualTo("REJECTED");
        assertThat(service.reject(giveOut.getId()).status()).isEqualTo("REJECTED");
        assertThat(giveOut.getUnsettledQuantity()).isZero();

        assertThatThrownBy(() -> service.approve(receipt.getId()))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("already rejected");
        assertThatThrownBy(() -> service.approve(giveOut.getId()))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("already rejected");
        verifyNoInteractions(stockMutationService);
        verify(notificationService).resolveWarehouseEntry(receipt.getId(), ReviewStatus.REJECTED, admin);
        verify(stockMutationService, never()).issueStock(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                any(), any(), any(), any(), any());
    }
}
