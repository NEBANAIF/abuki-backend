package com.company.erp.sales;

import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.notification.NotificationService;
import com.company.erp.notification.NotificationType;
import com.company.erp.security.BranchAccessService;
import com.company.erp.user.User;
import com.company.erp.user.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Everything about the DATE of a sale after it was entered: approving or rejecting a sale that was entered with a
 * past date, and changing a sale's date afterwards (Sales History). Who may do each is decided by the controller's
 * permission checks (SALE_DATE_APPROVE / SALE_EDIT_DATE).
 */
@Service
@RequiredArgsConstructor
public class SaleDateService {

    private final SaleRepository saleRepository;
    private final SaleVoidService saleVoidService;
    private final BranchAccessService branchAccessService;
    private final UserRepository userRepository;
    private final NotificationService notificationService;

    @PersistenceContext
    private EntityManager entityManager;

    /** The past date of a sale entered by someone without approval rights is accepted: it stays as it was entered. */
    @Transactional
    public void approve(UUID saleId) {
        Sale sale = find(saleId);
        requirePending(sale);
        sale.setDateApproval(DateApproval.APPROVED);
        notificationService.approveByReference("SALE", saleId, currentUser());
    }

    /** The past date is refused: the sale is voided (stock back, money reversed) with the reason on record. */
    @Transactional
    public void reject(UUID saleId, String reason) {
        Sale sale = find(saleId);
        requirePending(sale);
        saleVoidService.voidSale(saleId, "Past-dated sale rejected: " + reason);
        sale.setDateApproval(null);
        notificationService.approveByReference("SALE", saleId, currentUser());
    }

    /**
     * Moves a sale to another day. Everything that happened with the sale at checkout moves with it: its payments, its
     * loan, its stock movements, its ledger entries and the expenses entered with it, so reports and history agree.
     * (createdAt is write-once in JPA, so the dates are changed with direct updates, as for imported sales.)
     * A sale whose date now differs from the day it was entered counts as approved - an admin just set it.
     */
    @Transactional
    public void changeDate(UUID saleId, LocalDate newDate) {
        Sale sale = find(saleId);
        if (sale.getStatus() != SaleStatus.COMPLETED) {
            throw new BusinessRuleViolationException("Only a completed sale can change date");
        }
        if (newDate.isAfter(LocalDate.now())) {
            throw new BusinessRuleViolationException("The sale date cannot be in the future");
        }
        ZoneId zone = ZoneId.systemDefault();
        Instant recorded = sale.getRecordedAt() != null ? sale.getRecordedAt() : sale.getCreatedAt();
        LocalDate before = sale.getCreatedAt().atZone(zone).toLocalDate();
        LocalTime time = recorded.atZone(zone).toLocalTime();
        Instant at = newDate.atTime(time).atZone(zone).toInstant();
        boolean differsFromEntry = !newDate.equals(recorded.atZone(zone).toLocalDate());
        User actor = currentUser();

        entityManager.flush();
        entityManager.createNativeQuery("update sales set created_at = :t, updated_at = :t where id = :id")
                .setParameter("t", at).setParameter("id", saleId).executeUpdate();
        entityManager.createNativeQuery(differsFromEntry
                        ? "update sales set date_approval = 'APPROVED' where id = :id"
                        : "update sales set date_approval = null where id = :id")
                .setParameter("id", saleId).executeUpdate();
        entityManager.createNativeQuery(
                        "update payments set created_at = :t, updated_at = :t where reference_type = 'SALE' and reference_id = :id")
                .setParameter("t", at).setParameter("id", saleId).executeUpdate();
        entityManager.createNativeQuery("update loans set created_at = :t, updated_at = :t where sale_id = :id")
                .setParameter("t", at).setParameter("id", saleId).executeUpdate();
        entityManager.createNativeQuery(
                        "update stock_history set occurred_at = :t where reference_type = 'SALE' and reference_id = :id")
                .setParameter("t", at).setParameter("id", saleId).executeUpdate();
        entityManager.createNativeQuery(
                        "update financial_transactions set occurred_on = :d where reference_type = 'SALE' and reference_id = :id")
                .setParameter("d", newDate).setParameter("id", saleId).executeUpdate();
        entityManager.createNativeQuery("update expenses set expense_date = :d where sale_id = :id")
                .setParameter("d", newDate).setParameter("id", saleId).executeUpdate();

        notificationService.approveByReference("SALE", saleId, actor);   // a pending approval is settled by this edit
        notificationService.record(NotificationType.SALE_COMPLETED, "Sale date changed",
                sale.getSaleNumber() + " moved from " + before + " to " + newDate + " by " + actor.getName(),
                sale.getBranch(), actor, "SALE", saleId);
    }

    private Sale find(UUID saleId) {
        Sale sale = saleRepository.findById(saleId).orElseThrow(() -> ResourceNotFoundException.of("Sale", saleId));
        branchAccessService.assertCanWriteToBranch(sale.getBranch().getId());
        return sale;
    }

    private void requirePending(Sale sale) {
        if (sale.getDateApproval() != DateApproval.PENDING) {
            throw new BusinessRuleViolationException("Sale " + sale.getSaleNumber() + " is not waiting for date approval");
        }
    }

    private User currentUser() {
        return userRepository.findById(branchAccessService.currentUser().getUserId()).orElseThrow();
    }
}
