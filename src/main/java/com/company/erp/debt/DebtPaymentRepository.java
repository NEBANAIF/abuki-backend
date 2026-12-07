package com.company.erp.debt;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface DebtPaymentRepository extends JpaRepository<DebtPayment, UUID> {
    List<DebtPayment> findByDebtIdOrderByPaymentDateDescCreatedAtDesc(UUID debtId);

    /**
     * Gain (positive) or loss (negative) on goods given to suppliers in exchange settlements: what the goods were
     * agreed to be worth minus what they cost us. Zero when they are valued at cost. Feeds the profit figures.
     */
    @Query("""
            SELECT COALESCE(SUM(p.goodsValue - p.goodsCost), 0) FROM DebtPayment p
            WHERE p.settlementType <> com.company.erp.debt.DebtSettlementType.MONEY
              AND p.branch.id IN :branchIds AND p.paymentDate BETWEEN :from AND :to
            """)
    BigDecimal sumExchangeGainForBranchesInRange(@Param("branchIds") List<UUID> branchIds,
                                                 @Param("from") LocalDate from, @Param("to") LocalDate to);
}
