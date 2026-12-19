package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.EarlyRepayment;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Traces des remboursements anticipés (L8). */
@Repository
public interface EarlyRepaymentRepository extends JpaRepository<EarlyRepayment, UUID> {

    Optional<EarlyRepayment> findByPaymentId(UUID paymentId);
}
