package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.PaymentReversal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Contre-passations (une par paiement). */
@Repository
public interface PaymentReversalRepository extends JpaRepository<PaymentReversal, UUID> {

    Optional<PaymentReversal> findByPaymentId(UUID paymentId);
}
