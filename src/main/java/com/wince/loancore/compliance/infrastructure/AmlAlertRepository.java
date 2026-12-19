package com.wince.loancore.compliance.infrastructure;

import com.wince.loancore.compliance.domain.AmlAlert;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Alertes AML crédit (L9). */
@Repository
public interface AmlAlertRepository extends JpaRepository<AmlAlert, UUID> {

    boolean existsByRuleCodeAndLoanId(String ruleCode, UUID loanId);

    List<AmlAlert> findAllByOrderByCreatedAtDesc();
}
