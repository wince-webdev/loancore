package com.wince.loancore.scoring.infrastructure;

import com.wince.loancore.scoring.domain.ScorecardVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Versions de la grille (RG-SCO-02). */
@Repository
public interface ScorecardVersionRepository extends JpaRepository<ScorecardVersion, UUID> {

    Optional<ScorecardVersion> findByStatus(ScorecardVersion.Status status);

    List<ScorecardVersion> findAllByOrderByVersionDesc();

    boolean existsByVersion(int version);
}
