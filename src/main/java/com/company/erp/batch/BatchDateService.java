package com.company.erp.batch;

import com.company.erp.common.exception.BusinessRuleViolationException;
import com.company.erp.common.exception.ResourceNotFoundException;
import com.company.erp.security.BranchAccessService;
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
 * Changes the date a batch (and so the stock still in it) was entered. The date is what the Batches page shows and what
 * FIFO goes by: stock is sold oldest batch first, so moving a batch's date moves it in that order. The batch's first line
 * in Stock History (the one that put the stock in) moves with it. Quantities and costs are untouched.
 */
@Service
@RequiredArgsConstructor
public class BatchDateService {

    private final ProductBatchRepository productBatchRepository;
    private final BranchAccessService branchAccessService;

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional
    public void changeReceivedDate(UUID batchId, LocalDate newDate) {
        ProductBatch batch = productBatchRepository.findById(batchId)
                .orElseThrow(() -> ResourceNotFoundException.of("Batch", batchId));
        branchAccessService.assertCanWriteToBranch(batch.getBranch().getId());
        if (newDate.isAfter(LocalDate.now())) {
            throw new BusinessRuleViolationException("The entry date cannot be in the future");
        }
        batch.setReceivedDate(newDate);

        // today: now (never a time that has not happened yet); another day: midday
        LocalTime time = newDate.equals(LocalDate.now()) ? LocalTime.now() : LocalTime.NOON;
        Instant at = newDate.atTime(time).atZone(ZoneId.systemDefault()).toInstant();
        entityManager.flush();
        entityManager.createNativeQuery(
                        "update stock_history set occurred_at = :t where id = (select id from stock_history "
                                + "where batch_id = :b order by occurred_at asc limit 1)")
                .setParameter("t", at).setParameter("b", batchId).executeUpdate();
    }
}
