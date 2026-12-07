package com.company.erp.debt;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

public interface DebtPaymentItemRepository extends JpaRepository<DebtPaymentItem, UUID> {

    /** Units of one of a credit's own items already given back to the supplier. */
    @Query("SELECT COALESCE(SUM(i.quantity), 0) FROM DebtPaymentItem i WHERE i.debtItem.id = :debtItemId")
    long exchangedQuantity(@Param("debtItemId") UUID debtItemId);
}
