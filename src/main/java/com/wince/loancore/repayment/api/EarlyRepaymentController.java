package com.wince.loancore.repayment.api;

import com.wince.loancore.loan.domain.LoanReschedule;
import com.wince.loancore.repayment.application.EarlyRepaymentService;
import com.wince.loancore.repayment.application.EarlyRepaymentService.EarlyRepaymentResult;
import com.wince.loancore.repayment.application.EarlyRepaymentService.PayoffQuote;
import com.wince.loancore.shared.api.Actor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Remboursement anticipé et rééchelonnement (F-L9, phase L8) :
 * devis de solde, remboursement anticipé total ou partiel, rééchelonnement.
 */
@RestController
@RequestMapping("/api/v1/loans/{loanId}")
@Tag(name = "Remboursement anticipé", description = "Devis de solde, remboursement anticipé, rééchelonnement")
public class EarlyRepaymentController {

    private final EarlyRepaymentService service;

    public EarlyRepaymentController(EarlyRepaymentService service) {
        this.service = service;
    }

    public record EarlyRepaymentRequest(BigDecimal amount, String mode) {
    }

    public record RescheduleRequest(
            @Min(value = 1, message = "L'allongement minimum est de 1 mois")
            @Max(value = 60, message = "L'allongement maximum est de 60 mois") int extraMonths,
            BigDecimal annualRate,
            @NotBlank(message = "Le motif est obligatoire") String reason) {
    }

    public record RescheduleView(UUID id, UUID loanId, String reason, int previousTermMonths,
                                 int newTermMonths, BigDecimal previousRate, BigDecimal newRate) {
        static RescheduleView from(LoanReschedule r) {
            return new RescheduleView(r.getId(), r.getLoanId(), r.getReason(),
                    r.getPreviousTermMonths(), r.getNewTermMonths(), r.getPreviousRate(),
                    r.getNewRate());
        }
    }

    @Operation(summary = "Devis de solde",
            description = "Capital + intérêts courus (30/360) + pénalités + indemnité (RG-EAR-01)")
    @GetMapping("/payoff-quote")
    @PreAuthorize("hasRole('CUSTOMER')")
    public PayoffQuote payoffQuote(Authentication auth, @PathVariable UUID loanId,
                                   @RequestParam(required = false)
                                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        Actor actor = Actor.from(auth);
        return service.quote(actor.id(), actor.role(), loanId, date);
    }

    @Operation(summary = "Rembourser par anticipation",
            description = "CUSTOMER ; total si amount absent, sinon partiel avec mode (RG-EAR-02/03)")
    @PostMapping("/early-repayment")
    @PreAuthorize("hasRole('CUSTOMER')")
    public EarlyRepaymentResult earlyRepayment(
            Authentication auth, @PathVariable UUID loanId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody(required = false) EarlyRepaymentRequest request) {
        Actor actor = Actor.from(auth);
        BigDecimal amount = request == null ? null : request.amount();
        String mode = request == null ? null : request.mode();
        return service.repayEarly(actor.id(), actor.role(), loanId, amount, mode, idempotencyKey);
    }

    @Operation(summary = "Rééchelonner un prêt en retard",
            description = "CREDIT_MANAGER, motif obligatoire (RG-RES-01)")
    @PostMapping("/reschedule")
    @PreAuthorize("hasRole('CREDIT_MANAGER')")
    public RescheduleView reschedule(Authentication auth, @PathVariable UUID loanId,
                                     @Valid @RequestBody RescheduleRequest request) {
        Actor actor = Actor.from(auth);
        return RescheduleView.from(service.reschedule(actor.id(), loanId,
                request.extraMonths(), request.annualRate(), request.reason()));
    }
}
