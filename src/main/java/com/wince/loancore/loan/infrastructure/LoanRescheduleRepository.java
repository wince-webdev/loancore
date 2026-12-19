package com.wince.loancore.loan.infrastructure;

import com.wince.loancore.loan.domain.LoanReschedule;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Historique des rééchelonnements d'un prêt (L8). */
@Repository
public interface LoanRescheduleRepository extends JpaRepository<LoanReschedule, UUID> {

    List<LoanReschedule> findByLoanIdOrderByCreatedAtAsc(UUID loanId);
}
