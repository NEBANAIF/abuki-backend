package com.company.erp.transfer;

import com.company.erp.batch.BatchConsumption;
import com.company.erp.batch.ProductBatch;
import com.company.erp.batch.ProductBatchRepository;
import com.company.erp.branch.Branch;
import com.company.erp.branch.BranchRepository;
import com.company.erp.branch.BranchType;
import com.company.erp.common.audit.BaseEntity;
import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.inventory.StockMutationService;
import com.company.erp.notification.NotificationService;
import com.company.erp.product.Product;
import com.company.erp.product.ProductRepository;
import com.company.erp.roles.AccessRole;
import com.company.erp.security.BranchAccessService;
import com.company.erp.security.UserPrincipal;
import com.company.erp.stockhistory.StockMovementType;
import com.company.erp.stockhistory.StockReferenceType;
import com.company.erp.transfer.dto.CreateTransferItemRequest;
import com.company.erp.transfer.dto.CreateTransferRequest;
import com.company.erp.transfer.dto.ReceiveTransferRequest;
import com.company.erp.transfer.dto.RejectTransferRequest;
import com.company.erp.transfer.dto.ShipTransferRequest;
import com.company.erp.user.Role;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * REQUESTED -> SHIPPED -> RECEIVED -> SENDER_CONFIRMED -> COMPLETED: when stock moves, what is recorded, who is told,
 * and that nothing can be done twice or after completion.
 */
@ExtendWith(MockitoExtension.class)
class StockTransferServiceTest {

    @Mock private StockTransferRepository stockTransferRepository;
    @Mock private BranchRepository branchRepository;
    @Mock private ProductRepository productRepository;
    @Mock private UserRepository userRepository;
    @Mock private BranchAccessService branchAccessService;
    @Mock private StockMutationService stockMutationService;
    @Mock private ProductBatchRepository productBatchRepository;
    @Mock private NotificationService notificationService;

    private StockTransferService service;

    private Branch branchA;   // the sending branch (Main Warehouse)
    private Branch branchB;   // the requesting branch (Bole Store)
    private Product product;
    private User admin;

    @BeforeEach
    void setUp() {
        service = new StockTransferService(stockTransferRepository, branchRepository, productRepository,
                userRepository, branchAccessService, stockMutationService, productBatchRepository, notificationService);

        branchA = new Branch();
        branchA.setName("Main Warehouse");
        branchA.setType(BranchType.WAREHOUSE);
        setId(branchA, UUID.randomUUID());

        branchB = new Branch();
        branchB.setName("Bole Store");
        branchB.setType(BranchType.STORE);
        setId(branchB, UUID.randomUUID());

        product = new Product();
        product.setName("Cable 2.5mm");
        setId(product, UUID.randomUUID());

        admin = user("Super Admin", Role.SUPER_ADMIN, null);

        lenient().when(branchAccessService.currentUser()).thenReturn(new UserPrincipal(admin));
        lenient().when(userRepository.findById(any())).thenReturn(Optional.of(admin));
        lenient().when(userRepository.findByActiveTrue()).thenReturn(List.of(admin));
        lenient().when(branchRepository.findById(branchA.getId())).thenReturn(Optional.of(branchA));
        lenient().when(branchRepository.findById(branchB.getId())).thenReturn(Optional.of(branchB));
        lenient().when(productRepository.findById(any())).thenReturn(Optional.of(product));
        lenient().when(stockTransferRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(stockTransferRepository.existsByTransferNumber(any())).thenReturn(false);
    }

    // ------------------------------------------------------------------ 1. request

    @Test
    void aRequestMovesNoStockAndTellsBranchAsShippersAndTheAdmins() {
        User shipper = user("Shipper", Role.STORE_STAFF, branchA, "TRANSFER_SHIP");
        User receiverOnly = user("Counter", Role.STORE_STAFF, branchA, "TRANSFER_RECEIVE");   // may not ship: not told
        User inactive = user("Gone", Role.STORE_STAFF, branchA, "TRANSFER_SHIP");
        when(userRepository.findByActiveTrue()).thenReturn(List.of(admin, shipper, receiverOnly));   // inactive users are never returned

        var response = service.create(new CreateTransferRequest(branchA.getId(), branchB.getId(),
                List.of(new CreateTransferItemRequest(product.getId(), 100))));

        assertThat(response.status()).isEqualTo("REQUESTED");
        verifyNoInteractions(stockMutationService);
        assertThat(recipientsOfLastNotification()).containsExactlyInAnyOrder(admin.getId(), shipper.getId());
        assertThat(recipientsOfLastNotification()).doesNotContain(receiverOnly.getId(), inactive.getId());
    }

    @Test
    void aRequestCannotBeFromABranchToItself() {
        assertThatThrownBy(() -> service.create(new CreateTransferRequest(branchA.getId(), branchA.getId(),
                List.of(new CreateTransferItemRequest(product.getId(), 5)))))
                .isInstanceOf(BusinessRuleViolationException.class);
    }

    @Test
    void theSameProductCannotBeRequestedTwiceOnOneTransfer() {
        assertThatThrownBy(() -> service.create(new CreateTransferRequest(branchA.getId(), branchB.getId(),
                List.of(new CreateTransferItemRequest(product.getId(), 5), new CreateTransferItemRequest(product.getId(), 6)))))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("only once");
    }

    // ------------------------------------------------------------------ 2. ship

    @Test
    void shippingTakesTheShippedQuantityOutOfBranchAAndRecordsTheBatchesAndCosts() {
        StockTransfer transfer = transfer(TransferStatus.REQUESTED, 100);
        UUID batchId = UUID.randomUUID();
        when(stockMutationService.issueStock(any(), eq(branchA), eq(100), eq(StockMovementType.TRANSFER_OUT),
                any(), any(), eq(StockReferenceType.TRANSFER), eq(transfer.getId())))
                .thenReturn(List.of(new BatchConsumption(batchId, "BATCH-MAIN-0001", 100, BigDecimal.valueOf(110))));
        when(productBatchRepository.getReferenceById(batchId)).thenReturn(new ProductBatch());

        var response = service.ship(transfer.getId(), ship(transfer, 100));

        assertThat(response.status()).isEqualTo("SHIPPED");
        assertThat(transfer.getItems().get(0).getShippedQuantity()).isEqualTo(100);
        assertThat(transfer.getItems().get(0).getAllocations()).hasSize(1);
        assertThat(transfer.getItems().get(0).getAllocations().get(0).getUnitCost()).isEqualByComparingTo("110");
        verify(stockMutationService, never()).receiveStock(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(),
                any(), any(), any(), any(), any(), any());   // nothing arrives anywhere yet
    }

    @Test
    void shippingTellsBranchBsReceiversAndTheAdmins() {
        StockTransfer transfer = transfer(TransferStatus.REQUESTED, 100);
        User receiver = user("Receiver", Role.STORE_STAFF, branchB, "TRANSFER_RECEIVE");
        User shipperOfA = user("Shipper", Role.STORE_STAFF, branchA, "TRANSFER_SHIP");
        when(userRepository.findByActiveTrue()).thenReturn(List.of(admin, receiver, shipperOfA));
        shipsFine(transfer, 100);

        service.ship(transfer.getId(), ship(transfer, 100));

        assertThat(recipientsOfLastNotification()).containsExactlyInAnyOrder(admin.getId(), receiver.getId());
    }

    @Test
    void youCannotShipMoreThanWasRequestedOrNothingAtAll() {
        StockTransfer transfer = transfer(TransferStatus.REQUESTED, 100);

        assertThatThrownBy(() -> service.ship(transfer.getId(), ship(transfer, 101)))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("more");
        assertThatThrownBy(() -> service.ship(transfer.getId(), ship(transfer, 0)))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("at least one");
        verifyNoInteractions(stockMutationService);
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.REQUESTED);
    }

    @Test
    void aTransferCanBeShippedOnlyOnceSoStockIsNeverDeductedTwice() {
        StockTransfer transfer = transfer(TransferStatus.REQUESTED, 100);
        shipsFine(transfer, 100);
        service.ship(transfer.getId(), ship(transfer, 100));

        assertThatThrownBy(() -> service.ship(transfer.getId(), ship(transfer, 100)))
                .isInstanceOf(BusinessRuleViolationException.class);
        verify(stockMutationService, org.mockito.Mockito.times(1)).issueStock(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                any(), any(), any(), any(), any());
    }

    // ------------------------------------------------------------------ 3. receive and count

    @Test
    void receivingAddsWhatWasCountedAtTheShippedCostAndKeepsTheDiscrepancy() {
        StockTransfer transfer = shippedTransfer(100, 110);   // 100 shipped from one batch at cost 110

        var response = service.receive(transfer.getId(), received(transfer, 98));

        assertThat(response.status()).isEqualTo("RECEIVED");
        assertThat(transfer.getItems().get(0).getReceivedQuantity()).isEqualTo(98);
        assertThat(transfer.getItems().get(0).getDiscrepancyQuantity()).isEqualTo(2);   // kept for audit
        ArgumentCaptor<BigDecimal> cost = ArgumentCaptor.forClass(BigDecimal.class);
        verify(stockMutationService).receiveStock(any(), eq(branchB), eq(98), cost.capture(), any(LocalDate.class),
                eq(StockMovementType.TRANSFER_IN), any(), any(), eq(StockReferenceType.TRANSFER), eq(transfer.getId()));
        assertThat(cost.getValue()).isEqualByComparingTo("110");   // the shipped batch's exact cost
        // nothing more is taken out of A: the shipment already left it
        verify(stockMutationService, never()).issueStock(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(),
                any(), any(), any(), any());
    }

    @Test
    void unitsArrivingAreTakenFromTheShippedBatchesInOrderEachAtItsOwnCost() {
        StockTransfer transfer = transfer(TransferStatus.SHIPPED, 100);
        StockTransferItem item = transfer.getItems().get(0);
        item.setShippedQuantity(100);
        item.addAllocation(allocation(60, 100));   // 60 units at cost 100
        item.addAllocation(allocation(40, 130));   // 40 units at cost 130

        service.receive(transfer.getId(), received(transfer, 70));   // 70 arrive: 60 + 10

        verify(stockMutationService).receiveStock(any(), eq(branchB), eq(60), eq(BigDecimal.valueOf(100)), any(), any(), any(), any(), any(), any());
        verify(stockMutationService).receiveStock(any(), eq(branchB), eq(10), eq(BigDecimal.valueOf(130)), any(), any(), any(), any(), any(), any());
        assertThat(item.getDiscrepancyQuantity()).isEqualTo(30);
    }

    @Test
    void youCannotReceiveMoreThanWasShipped() {
        StockTransfer transfer = shippedTransfer(100, 110);

        assertThatThrownBy(() -> service.receive(transfer.getId(), received(transfer, 101)))
                .isInstanceOf(BusinessRuleViolationException.class).hasMessageContaining("more");
        verifyNoInteractions(stockMutationService);
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.SHIPPED);
    }

    @Test
    void aTransferCanBeReceivedOnlyOnceSoStockIsNeverAddedTwice() {
        StockTransfer transfer = shippedTransfer(100, 110);
        service.receive(transfer.getId(), received(transfer, 98));

        assertThatThrownBy(() -> service.receive(transfer.getId(), received(transfer, 98)))
                .isInstanceOf(BusinessRuleViolationException.class);
        verify(stockMutationService, org.mockito.Mockito.times(1)).receiveStock(any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void receivingBeforeItIsShippedIsRefused() {
        StockTransfer transfer = transfer(TransferStatus.REQUESTED, 100);

        assertThatThrownBy(() -> service.receive(transfer.getId(), received(transfer, 10)))
                .isInstanceOf(BusinessRuleViolationException.class);
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void receivingTellsBranchAsConfirmersAndTheAdmins() {
        StockTransfer transfer = shippedTransfer(100, 110);
        User confirmer = user("Confirmer", Role.STORE_STAFF, branchA, "TRANSFER_CONFIRM");
        User shipperOnly = user("Shipper", Role.STORE_STAFF, branchA, "TRANSFER_SHIP");
        when(userRepository.findByActiveTrue()).thenReturn(List.of(admin, confirmer, shipperOnly));

        service.receive(transfer.getId(), received(transfer, 98));

        assertThat(recipientsOfLastNotification()).containsExactlyInAnyOrder(admin.getId(), confirmer.getId());
    }

    // ------------------------------------------------------------------ 4. sender confirms

    @Test
    void theSenderConfirmsAndEveryAdminIsToldRegardlessOfBranch() {
        StockTransfer transfer = transfer(TransferStatus.RECEIVED, 100);
        User otherAdmin = user("Other Admin", Role.STORE_MANAGER, branchB, "TRANSFER_ADMIN_APPROVE");
        User confirmer = user("Confirmer", Role.STORE_STAFF, branchA, "TRANSFER_CONFIRM");
        when(userRepository.findByActiveTrue()).thenReturn(List.of(admin, otherAdmin, confirmer));

        var response = service.confirm(transfer.getId(), "ok");

        assertThat(response.status()).isEqualTo("SENDER_CONFIRMED");
        assertThat(recipientsOfLastNotification()).containsExactlyInAnyOrder(admin.getId(), otherAdmin.getId());
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void confirmingIsOnlyPossibleOnceItWasReceived() {
        StockTransfer transfer = transfer(TransferStatus.SHIPPED, 100);

        assertThatThrownBy(() -> service.confirm(transfer.getId(), null)).isInstanceOf(BusinessRuleViolationException.class);
    }

    // ------------------------------------------------------------------ 5. admin completes

    @Test
    void theAdminCompletesItAndItIsLockedAndBothBranchesViewersAreTold() {
        StockTransfer transfer = transfer(TransferStatus.SENDER_CONFIRMED, 100);
        User viewerA = user("Viewer A", Role.STORE_STAFF, branchA, "TRANSFER_VIEW");
        User viewerB = user("Viewer B", Role.STORE_STAFF, branchB, "TRANSFER_VIEW");
        User noView = user("No view", Role.STORE_STAFF, branchB, "TRANSFER_SHIP");
        User elsewhere = user("Elsewhere", Role.STORE_STAFF, otherBranch(), "TRANSFER_VIEW");
        when(userRepository.findByActiveTrue()).thenReturn(List.of(admin, viewerA, viewerB, noView, elsewhere));

        var response = service.complete(transfer.getId(), "approved");

        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.locked()).isTrue();
        assertThat(transfer.isLocked()).isTrue();
        assertThat(recipientsOfLastNotification()).containsExactlyInAnyOrder(viewerA.getId(), viewerB.getId());
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void aCompletedTransferCannotBeProcessedOrChangedAgain() {
        StockTransfer transfer = transfer(TransferStatus.COMPLETED, 100);
        transfer.getItems().get(0).setShippedQuantity(100);

        assertThatThrownBy(() -> service.complete(transfer.getId(), null)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.confirm(transfer.getId(), null)).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.ship(transfer.getId(), ship(transfer, 10))).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.receive(transfer.getId(), received(transfer, 10))).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.cancel(transfer.getId())).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.reject(transfer.getId(), new RejectTransferRequest("no"))).isInstanceOf(BusinessRuleViolationException.class);
        verifyNoInteractions(stockMutationService);
    }

    @Test
    void aTransferCannotBeCompletedBeforeTheSenderConfirmed() {
        StockTransfer transfer = transfer(TransferStatus.RECEIVED, 100);

        assertThatThrownBy(() -> service.complete(transfer.getId(), null)).isInstanceOf(BusinessRuleViolationException.class);
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.RECEIVED);
    }

    // ------------------------------------------------------------------ report

    @Test
    void theReportShowsRequestedShippedReceivedAndTheDiscrepancy() {
        StockTransfer transfer = transfer(TransferStatus.COMPLETED, 100);
        StockTransferItem item = transfer.getItems().get(0);
        item.setShippedQuantity(100);
        item.setReceivedQuantity(98);
        item.setDiscrepancyQuantity(2);
        transfer.setCompletedBy(admin);
        when(stockTransferRepository.findById(transfer.getId())).thenReturn(Optional.of(transfer));
        when(branchAccessService.canReadEitherBranch(branchA.getId(), branchB.getId())).thenReturn(true);

        var report = service.report(transfer.getId());

        assertThat(report.requestedQuantity()).isEqualTo(100);
        assertThat(report.shippedQuantity()).isEqualTo(100);
        assertThat(report.receivedQuantity()).isEqualTo(98);
        assertThat(report.discrepancyQuantity()).isEqualTo(2);
        assertThat(report.sourceBranchName()).isEqualTo("Main Warehouse");
        assertThat(report.destinationBranchName()).isEqualTo("Bole Store");
        assertThat(report.status()).isEqualTo("COMPLETED");
    }

    // ------------------------------------------------------------------ cut short

    @Test
    void aRequestCanBeRejectedOrCancelledOnlyWhileItIsStillRequested() {
        StockTransfer toReject = transfer(TransferStatus.REQUESTED, 100);
        StockTransfer toCancel = transfer(TransferStatus.REQUESTED, 100);
        StockTransfer shipped = transfer(TransferStatus.SHIPPED, 100);

        assertThat(service.reject(toReject.getId(), new RejectTransferRequest("not enough")).status()).isEqualTo("REJECTED");
        assertThat(service.cancel(toCancel.getId()).status()).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> service.cancel(shipped.getId())).isInstanceOf(BusinessRuleViolationException.class);
        assertThatThrownBy(() -> service.reject(shipped.getId(), new RejectTransferRequest("late"))).isInstanceOf(BusinessRuleViolationException.class);
        verifyNoInteractions(stockMutationService);
    }

    // ------------------------------------------------------------------ helpers

    @SuppressWarnings("unchecked")
    private Set<UUID> recipientsOfLastNotification() {
        ArgumentCaptor<java.util.Collection<UUID>> recipients = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(notificationService, org.mockito.Mockito.atLeastOnce()).recordForUsers(any(), any(), any(), any(), any(), any(),
                any(), recipients.capture());
        return new HashSet<>(recipients.getValue());
    }

    private ShipTransferRequest ship(StockTransfer transfer, int quantity) {
        return new ShipTransferRequest(
                List.of(new ShipTransferRequest.Item(transfer.getItems().get(0).getId(), quantity)), "on the truck");
    }

    private ReceiveTransferRequest received(StockTransfer transfer, int quantity) {
        return new ReceiveTransferRequest(
                List.of(new ReceiveTransferRequest.Item(transfer.getItems().get(0).getId(), quantity)), "counted at the door");
    }

    private void shipsFine(StockTransfer transfer, int quantity) {
        UUID batchId = UUID.randomUUID();
        lenient().when(stockMutationService.issueStock(any(), any(), eq(quantity), any(), any(), any(), any(), any()))
                .thenReturn(List.of(new BatchConsumption(batchId, "BATCH-1", quantity, BigDecimal.valueOf(110))));
        lenient().when(productBatchRepository.getReferenceById(batchId)).thenReturn(new ProductBatch());
    }

    private StockTransferAllocation allocation(int quantity, int unitCost) {
        StockTransferAllocation a = new StockTransferAllocation();
        a.setQuantityAllocated(quantity);
        a.setUnitCost(BigDecimal.valueOf(unitCost));
        return a;
    }

    private StockTransfer shippedTransfer(int quantity, int unitCost) {
        StockTransfer transfer = transfer(TransferStatus.SHIPPED, quantity);
        StockTransferItem item = transfer.getItems().get(0);
        item.setShippedQuantity(quantity);
        item.addAllocation(allocation(quantity, unitCost));
        return transfer;
    }

    /** A transfer in the given status, found (and row-locked) by id like the real repository would. */
    private StockTransfer transfer(TransferStatus status, int quantity) {
        StockTransfer transfer = new StockTransfer();
        setId(transfer, UUID.randomUUID());
        transfer.setTransferNumber("TRF-20260115-1234");
        transfer.setSourceBranch(branchA);
        transfer.setDestinationBranch(branchB);
        transfer.setStatus(status);
        transfer.setRequestedBy(admin);

        StockTransferItem item = new StockTransferItem();
        setId(item, UUID.randomUUID());
        item.setProduct(product);
        item.setQuantity(quantity);
        transfer.addItem(item);

        lenient().when(stockTransferRepository.findByIdForUpdate(transfer.getId())).thenReturn(Optional.of(transfer));
        lenient().when(stockTransferRepository.findById(transfer.getId())).thenReturn(Optional.of(transfer));
        return transfer;
    }

    private Branch otherBranch() {
        Branch b = new Branch();
        b.setName("Elsewhere");
        b.setType(BranchType.STORE);
        setId(b, UUID.randomUUID());
        return b;
    }

    private User user(String name, Role role, Branch branch, String... permissions) {
        User u = new User();
        u.setName(name);
        u.setRole(role);
        u.setBranch(branch);
        u.setActive(true);
        AccessRole accessRole = new AccessRole();
        accessRole.setName(name + " role");
        accessRole.setBaseRole(role);
        accessRole.setPermissions(new HashSet<>(Set.of(permissions)));
        u.setAccessRole(accessRole);
        setId(u, UUID.randomUUID());
        return u;
    }

    private void setId(BaseEntity entity, UUID id) {
        try {
            Field field = BaseEntity.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(entity, id);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
