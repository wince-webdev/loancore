package com.wince.loancore.compliance.api;

import com.wince.loancore.compliance.domain.AmlAlert;
import com.wince.loancore.compliance.infrastructure.AmlAlertRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Alertes AML crédit (RG-AML-01), lecture par CREDIT_MANAGER, ADMIN, AUDITOR. */
@RestController
@RequestMapping("/api/v1/compliance")
@Tag(name = "Conformité", description = "Alertes AML crédit")
public class ComplianceController {

    private final AmlAlertRepository alerts;

    public ComplianceController(AmlAlertRepository alerts) {
        this.alerts = alerts;
    }

    public record AlertView(UUID id, String ruleCode, UUID customerId, UUID loanId,
                            UUID paymentId, String severity, String status, String details,
                            Instant createdAt) {
        static AlertView from(AmlAlert a) {
            return new AlertView(a.getId(), a.getRuleCode(), a.getCustomerId(), a.getLoanId(),
                    a.getPaymentId(), a.getSeverity(), a.getStatus(), a.getDetails(), a.getCreatedAt());
        }
    }

    @Operation(summary = "Lister les alertes AML", description = "Plus récentes d'abord")
    @GetMapping("/alerts")
    @PreAuthorize("hasAnyRole('CREDIT_MANAGER','ADMIN','AUDITOR')")
    public List<AlertView> alerts() {
        return alerts.findAllByOrderByCreatedAtDesc().stream().map(AlertView::from).toList();
    }
}
