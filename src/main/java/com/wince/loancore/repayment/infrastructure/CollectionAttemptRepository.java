package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.AttemptResult;
import com.wince.loancore.repayment.domain.CollectionAttempt;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Tentatives de prélèvement automatique (L6/L7). */
@Repository
public interface CollectionAttemptRepository extends JpaRepository<CollectionAttempt, UUID> {

    boolean existsByInstallmentIdAndAttemptDate(UUID installmentId, LocalDate attemptDate);

    List<CollectionAttempt> findByLoanIdOrderByCreatedAtAsc(UUID loanId);

    List<CollectionAttempt> findByInstallmentIdAndAttemptDate(UUID installmentId, LocalDate attemptDate);

    long countByResult(AttemptResult result);
}
