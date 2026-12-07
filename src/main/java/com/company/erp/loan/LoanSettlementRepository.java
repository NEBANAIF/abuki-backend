package com.company.erp.loan;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LoanSettlementRepository extends JpaRepository<LoanSettlement, UUID> {
    List<LoanSettlement> findByLoanIdOrderBySettlementDateAscCreatedAtAsc(UUID loanId);
}
