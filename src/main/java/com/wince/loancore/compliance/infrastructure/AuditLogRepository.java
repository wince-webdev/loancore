package com.wince.loancore.compliance.infrastructure;

import com.wince.loancore.compliance.domain.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Journal d'audit append-only (écritures L3, lecture en L10). */
@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {
}
