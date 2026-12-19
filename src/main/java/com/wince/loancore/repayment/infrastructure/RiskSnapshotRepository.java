package com.wince.loancore.repayment.infrastructure;

import com.wince.loancore.repayment.domain.RiskSnapshot;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Instantanés de risque quotidiens (RG-RPT-06) — une ligne par date. */
@Repository
public interface RiskSnapshotRepository extends JpaRepository<RiskSnapshot, UUID> {

    Optional<RiskSnapshot> findBySnapshotDate(LocalDate snapshotDate);

    boolean existsBySnapshotDate(LocalDate snapshotDate);

    List<RiskSnapshot> findTop10ByOrderBySnapshotDateDesc();
}
