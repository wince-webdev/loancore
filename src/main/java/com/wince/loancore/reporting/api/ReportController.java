package com.wince.loancore.reporting.api;

import com.wince.loancore.reporting.application.ReportingService;
import com.wince.loancore.reporting.application.ReportingService.AgingBucket;
import com.wince.loancore.reporting.application.ReportingService.CashflowMonth;
import com.wince.loancore.reporting.application.ReportingService.PortfolioReport;
import com.wince.loancore.reporting.application.ReportingService.ProvisioningReport;
import com.wince.loancore.reporting.domain.RiskSnapshot;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Rapports de pilotage (F-L10) : portefeuille, balance âgée, provisions,
 * prévision de trésorerie, évolution des instantanés. Réservés à
 * CREDIT_MANAGER, ADMIN et AUDITOR (matrice §6).
 */
@RestController
@RequestMapping("/api/v1/reports")
@PreAuthorize("hasAnyRole('CREDIT_MANAGER','ADMIN','AUDITOR')")
@Tag(name = "Rapports", description = "Pilotage du risque et du portefeuille")
public class ReportController {

    private final ReportingService reporting;

    public ReportController(ReportingService reporting) {
        this.reporting = reporting;
    }

    @Operation(summary = "Portefeuille", description = "Encours, PAR30/90, activité du mois (RG-RPT-01/02)")
    @GetMapping("/portfolio")
    public PortfolioReport portfolio() {
        return reporting.portfolio();
    }

    @Operation(summary = "Balance âgée", description = "Encours par tranche de retard (RG-RPT-03)")
    @GetMapping("/aging")
    public List<AgingBucket> aging() {
        return reporting.aging();
    }

    @Operation(summary = "Provisions", description = "Provisions requises par classe de risque (RG-RPT-04)")
    @GetMapping("/provisioning")
    public ProvisioningReport provisioning() {
        return reporting.provisioning();
    }

    @Operation(summary = "Prévision de trésorerie", description = "Encaissements attendus par mois (RG-RPT-05)")
    @GetMapping("/cashflow-forecast")
    public List<CashflowMonth> cashflowForecast(
            @RequestParam(defaultValue = "12") int months) {
        return reporting.cashflowForecast(months);
    }

    @Operation(summary = "Instantanés quotidiens", description = "Évolution des indicateurs (RG-RPT-06)")
    @GetMapping("/snapshots")
    public List<RiskSnapshot> snapshots() {
        return reporting.snapshots();
    }
}
