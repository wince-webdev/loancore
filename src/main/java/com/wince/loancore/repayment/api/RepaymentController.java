package com.wince.loancore.repayment.api;

import com.wince.loancore.loan.application.LoanService;
import com.wince.loancore.repayment.application.RepaymentResult;
import com.wince.loancore.repayment.application.RepaymentService;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Remboursements (F-L7) : paiement manuel idempotent
 * ({@code Idempotency-Key} obligatoire, RG-REP-01) et historique.
 */
@RestController
@RequestMapping("/api/v1/loans/{loanId}")
@Tag(name = "Remboursements", description = "Paiements, allocation, prélèvements")
public class RepaymentController {

    private final RepaymentService repayments;
    private final LoanService loans;

    public RepaymentController(RepaymentService repayments, LoanService loans) {
        this.repayments = repayments;
        this.loans = loans;
    }

    public record RepaymentRequest(
            @NotNull(message = "Le montant est obligatoire")
            @DecimalMin(value = "0.01", message = "Le montant doit être positif")
            BigDecimal amount) {
    }

    public record PaymentView(UUID id, String status, BigDecimal amount, String channel,
                              UUID fincorePostingId, Instant createdAt, Instant completedAt,
                              String failureReason) {
        static PaymentView from(Payment p) {
            return new PaymentView(p.getId(), p.getStatus().name(), p.getAmount(),
                    p.getChannel().name(), p.getFincorePostingId(), p.getCreatedAt(),
                    p.getCompletedAt(), p.getFailureReason());
        }
    }

    @Operation(summary = "Rembourser un prêt",
            description = "CUSTOMER propriétaire ; Idempotency-Key obligatoire (RG-REP-01)")
    @PostMapping("/repayments")
    @PreAuthorize("hasRole('CUSTOMER')")
    public RepaymentResult repay(Authentication auth, @PathVariable UUID loanId,
                                 @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                 @Valid @RequestBody RepaymentRequest request) {
        var actor = actor(auth);
        return repayments.repay(actor.id(), actor.role(), loanId, request.amount(), idempotencyKey);
    }

    @Operation(summary = "Historique des paiements d'un prêt")
    @GetMapping("/payments")
    public List<PaymentView> payments(Authentication auth, @PathVariable UUID loanId) {
        var actor = actor(auth);
        loans.visibleTo(actor.id(), actor.role(), loanId);
        return repayments.paymentsOf(loanId).stream().map(PaymentView::from).toList();
    }

    private record Actor(UUID id, String role) {
    }

    private Actor actor(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            throw new LoanCoreException(ErrorCode.UNAUTHENTICATED, "Jeton FinCore requis.");
        }
        String role = auth.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring("ROLE_".length()))
                .sorted()
                .findFirst().orElse("CUSTOMER");
        return new Actor(UUID.fromString(jwt.getSubject()), role);
    }
}
