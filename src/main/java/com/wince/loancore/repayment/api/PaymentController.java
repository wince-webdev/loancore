package com.wince.loancore.repayment.api;

import com.wince.loancore.repayment.application.PaymentReversalService;
import com.wince.loancore.repayment.application.PaymentReversalService.ReversalResult;
import com.wince.loancore.shared.api.Actor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Contre-passation d'un paiement (matrice §6, CREDIT_MANAGER). */
@RestController
@RequestMapping("/api/v1/payments")
@Tag(name = "Paiements", description = "Contre-passation")
public class PaymentController {

    private final PaymentReversalService reversals;

    public PaymentController(PaymentReversalService reversals) {
        this.reversals = reversals;
    }

    public record ReversalRequest(@NotBlank(message = "Le motif est obligatoire") String reason) {
    }

    @Operation(summary = "Contre-passer un paiement", description = "CREDIT_MANAGER, motif obligatoire")
    @PostMapping("/{id}/reversal")
    @PreAuthorize("hasRole('CREDIT_MANAGER')")
    public ReversalResult reverse(Authentication auth, @PathVariable UUID id,
                                  @Valid @RequestBody ReversalRequest request) {
        Actor actor = Actor.from(auth);
        return reversals.reverse(actor.id(), id, request.reason());
    }
}
