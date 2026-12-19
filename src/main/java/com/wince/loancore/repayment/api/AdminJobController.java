package com.wince.loancore.repayment.api;

import com.wince.loancore.repayment.application.CollectionService;
import com.wince.loancore.reporting.application.ReportingService;
import com.wince.loancore.reporting.application.RiskService;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Relance manuelle des traitements planifiés (ADMIN, matrice §6) :
 * {@code POST /admin/jobs/{name}/run?date=}. Chaque traitement est idempotent
 * pour un jour métier donné ({@code job_run}).
 */
@RestController
@RequestMapping("/api/v1/admin/jobs")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Administration", description = "Traitements planifiés")
public class AdminJobController {

    private final RiskService risk;
    private final CollectionService collection;
    private final ReportingService reporting;
    private final Clock clock;

    public AdminJobController(RiskService risk, CollectionService collection,
                              ReportingService reporting, Clock clock) {
        this.risk = risk;
        this.collection = collection;
        this.reporting = reporting;
        this.clock = clock;
    }

    @Operation(summary = "Relancer un traitement", description = "risk | collection | snapshot (idempotent par date)")
    @PostMapping("/{name}/run")
    public Object run(@PathVariable String name,
                      @RequestParam(required = false)
                      @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        LocalDate day = date != null ? date : LocalDate.now(clock);
        return switch (name) {
            case "risk" -> risk.runDailyRisk(day);
            case "collection" -> collection.runDailyCollection(day);
            case "snapshot" -> reporting.runDailySnapshot(day);
            default -> throw new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                    "Traitement inconnu : " + name + " (attendu : risk, collection, snapshot).");
        };
    }
}
