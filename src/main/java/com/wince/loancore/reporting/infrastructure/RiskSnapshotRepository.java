package com.wince.loancore.reporting.infrastructure;

import com.wince.loancore.reporting.domain.RiskSnapshot;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Instantanés quotidiens du risque (RG-RPT-06). */
@Repository
public interface RiskSnapshotRepository extends JpaRepository<RiskSnapshot, UUID> {

    Optional<RiskSnapshot> findBySnapshotDate(LocalDate snapshotDate);

    List<RiskSnapshot> findAllByOrderBySnapshotDateAsc();
}
