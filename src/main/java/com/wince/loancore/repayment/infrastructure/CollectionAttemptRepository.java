package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.CollectionAttempt;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Tentatives d'auto-débit — jamais deux fois le même jour sur une échéance. */
@Repository
public interface CollectionAttemptRepository extends JpaRepository<CollectionAttempt, UUID> {

    boolean existsByIdempotencyKey(String idempotencyKey);

    Optional<CollectionAttempt> findByIdempotencyKey(String idempotencyKey);

    Optional<CollectionAttempt> findByInstallmentIdAndAttemptDate(
            UUID installmentId, LocalDate attemptDate);

    List<CollectionAttempt> findByLoanIdOrderByCreatedAtAsc(UUID loanId);

    long countByResult(CollectionAttempt.Result result);
}
