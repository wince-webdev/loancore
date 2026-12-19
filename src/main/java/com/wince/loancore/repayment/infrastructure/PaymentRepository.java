package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.Payment;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Paiements enregistrés — accès par clé d'idempotence (RG-REP-01). */
@Repository
public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    List<Payment> findByLoanIdOrderByCreatedAtAsc(UUID loanId);

    long countByLoanIdAndStatus(UUID loanId, Payment.Status status);
}
