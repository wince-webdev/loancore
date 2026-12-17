package com.wince.loancore.scoring.infrastructure;

import com.wince.loancore.scoring.domain.ScoringResult;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Résultats de scoring immuables (lecture en L3, écriture en L4). */
@Repository
public interface ScoringResultRepository extends JpaRepository<ScoringResult, UUID> {

    /** Dernier résultat calculé pour une demande. */
    Optional<ScoringResult> findFirstByApplicationIdOrderByComputedAtDesc(UUID applicationId);
}
