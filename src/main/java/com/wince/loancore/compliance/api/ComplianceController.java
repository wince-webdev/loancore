package com.wince.loancore.compliance.api;

import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.compliance.domain.AmlAlert;
import com.wince.loancore.compliance.infrastructure.AmlAlertRepository;
import com.wince.loancore.shared.api.Actor;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Alertes AML crédit (RG-AML-01) : consultation par CREDIT_MANAGER, ADMIN et
 * AUDITOR ; traitement (REVIEWED / DISMISSED) par CREDIT_MANAGER et ADMIN
 * seulement — l'AUDITOR est en lecture seule (matrice §6).
 */
@RestController
@RequestMapping("/api/v1/compliance")
@Tag(name = "Conformité", description = "Alertes AML crédit")
public class ComplianceController {

    private final AmlAlertRepository alerts;
    private final AuditWriter audit;

    public ComplianceController(AmlAlertRepository alerts, AuditWriter audit) {
        this.alerts = alerts;
        this.audit = audit;
    }

    public record AlertView(UUID id, String ruleCode, UUID customerId, UUID loanId,
                            UUID paymentId, String severity, String status, String details,
                            Instant createdAt) {
        static AlertView from(AmlAlert a) {
            return new AlertView(a.getId(), a.getRuleCode(), a.getCustomerId(), a.getLoanId(),
                    a.getPaymentId(), a.getSeverity(), a.getStatus(), a.getDetails(), a.getCreatedAt());
        }
    }

    public record AlertUpdateRequest(
            @NotBlank(message = "Le statut est obligatoire")
            @Pattern(regexp = "REVIEWED|DISMISSED",
                     message = "Statut attendu : REVIEWED ou DISMISSED")
            String status) {
    }

    @Operation(summary = "Lister les alertes AML", description = "Plus récentes d'abord")
    @GetMapping("/alerts")
    @PreAuthorize("hasAnyRole('CREDIT_MANAGER','ADMIN','AUDITOR')")
    public List<AlertView> alerts() {
        return alerts.findAllByOrderByCreatedAtDesc().stream().map(AlertView::from).toList();
    }

    @Operation(summary = "Traiter une alerte AML",
            description = "CREDIT_MANAGER ou ADMIN ; statut REVIEWED ou DISMISSED")
    @PatchMapping("/alerts/{id}")
    @PreAuthorize("hasAnyRole('CREDIT_MANAGER','ADMIN')")
    @Transactional
    public AlertView update(Authentication auth, @PathVariable UUID id,
                            @Valid @RequestBody AlertUpdateRequest request) {
        Actor actor = Actor.from(auth);
        AmlAlert alert = alerts.findById(id)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Alerte introuvable : " + id));
        alert.setStatus(request.status());
        alerts.save(alert);
        audit.write("AML_ALERT_" + request.status(), actor.id(), actor.role(), "AmlAlert", id,
                "{\"ruleCode\":\"" + alert.getRuleCode() + "\"}");
        return AlertView.from(alert);
    }
}
