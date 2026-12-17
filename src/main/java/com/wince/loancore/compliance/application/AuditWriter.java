package com.wince.loancore.compliance.application;

import com.wince.loancore.compliance.domain.AuditLog;
import com.wince.loancore.compliance.infrastructure.AuditLogRepository;
import com.wince.loancore.shared.infrastructure.CorrelationIdFilter;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Écrit une ligne d'audit dans la transaction courante (même commit que
 * l'action métier : jamais d'audit sans l'action, ni inverse).
 */
@Service
public class AuditWriter {

    private final AuditLogRepository repository;

    public AuditWriter(AuditLogRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void write(String action, UUID actorId, String actorRole,
                      String entityType, UUID entityId, String detailsJson) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        repository.save(new AuditLog(action, actorId, actorRole, entityType, entityId,
                detailsJson, correlationId));
    }
}
