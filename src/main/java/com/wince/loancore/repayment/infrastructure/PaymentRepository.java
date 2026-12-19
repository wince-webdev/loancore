package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Paiements idempotents (L6). */
@Repository
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    List<Payment> findByLoanIdOrderByCreatedAtAsc(UUID loanId);

    List<Payment> findByStatus(PaymentStatus status);

    List<Payment> findByStatusAndCompletedAtBetween(PaymentStatus status, Instant from, Instant to);

    boolean existsByLoanIdAndStatus(UUID loanId, PaymentStatus status);

    long countByLoanIdAndStatus(UUID loanId, PaymentStatus status);
}
