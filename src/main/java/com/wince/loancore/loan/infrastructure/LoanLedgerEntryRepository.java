package com.wince.loancore.loan.infrastructure;

import com.wince.loancore.loan.domain.LoanLedgerEntry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Sous-grand-livre immuable (insertions uniquement, trigger V6). */
@Repository
public interface LoanLedgerEntryRepository extends JpaRepository<LoanLedgerEntry, Long> {

    List<LoanLedgerEntry> findByLoanIdOrderByIdAsc(UUID loanId);

    /** Écritures financières d'une journée (réconciliation RG-INT-06). */
    List<LoanLedgerEntry> findByCreatedAtBetweenAndFincorePostingIdNotNull(Instant from, Instant to);

    /** Toutes les écritures d'une période (rapports RG-RPT-01). */
    List<LoanLedgerEntry> findByCreatedAtBetween(Instant from, Instant to);

    boolean existsByExternalReference(String externalReference);
}
