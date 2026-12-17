package com.wince.loancore.application.api;

import com.wince.loancore.application.domain.ApplicationDocument;
import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.domain.Decision;
import com.wince.loancore.application.domain.LoanApplication;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** DTOs du module demande (§3.2 : records validés, entités jamais exposées). */
public final class ApplicationDtos {

    private ApplicationDtos() {
    }

    /** Création d'un brouillon (le client vient du JWT, jamais du corps). */
    public record CreateApplicationRequest(
            @NotNull(message = "Le produit est obligatoire") Long productId,
            @NotNull(message = "Le montant demandé est obligatoire")
            @DecimalMin(value = "0.0001", message = "Le montant demandé doit être positif") BigDecimal requestedAmount,
            @NotNull(message = "La durée demandée est obligatoire")
            @Min(value = 1, message = "La durée doit être d'au moins 1 mois") Integer requestedTermMonths,
            String purpose,
            UUID disbursementAccountId,
            UUID repaymentAccountId,
            BigDecimal monthlyNetIncome,
            BigDecimal otherMonthlyObligations,
            String employmentType,
            String employerName,
            @Min(value = 0, message = "L'ancienneté ne peut pas être négative") Integer seniorityMonths) {
    }

    /** Modification d'un brouillon / apport de complément (NEEDS_INFO). */
    public record UpdateApplicationRequest(
            BigDecimal requestedAmount,
            Integer requestedTermMonths,
            String purpose,
            UUID disbursementAccountId,
            UUID repaymentAccountId,
            BigDecimal monthlyNetIncome,
            BigDecimal otherMonthlyObligations,
            String employmentType,
            String employerName,
            Integer seniorityMonths) {
    }

    /** Proposition de décision par l'analyste (prepared_by). */
    public record PrepareDecisionRequest(
            @NotNull(message = "La proposition est obligatoire") Decision proposedDecision,
            BigDecimal proposedAmount,
            Integer proposedTermMonths,
            String reason) {
    }

    /** Décision finale (decided_by ≠ prepared_by, RG-APP-05). */
    public record DecisionRequest(
            @NotNull(message = "La décision est obligatoire") Decision decision,
            String decisionReason,
            BigDecimal approvedAmount,
            Integer approvedTermMonths) {

        /** RG-APP-06 : tout refus est motivé. */
        @AssertTrue(message = "Un refus doit être motivé (code + commentaire)")
        public boolean refusalIsMotivated() {
            return decision != Decision.REJECTED
                    || (decisionReason != null && !decisionReason.isBlank());
        }
    }

    /** Demande de complément d'information. */
    public record RequestInfoRequest(
            @NotNull(message = "Le motif de la demande de complément est obligatoire") String reason) {
    }

    /** Vue d'une demande de crédit. */
    public record ApplicationResponse(
            UUID id, String reference, UUID customerId, Long productId,
            BigDecimal requestedAmount, int requestedTermMonths, String purpose,
            UUID disbursementAccountId, UUID repaymentAccountId,
            BigDecimal monthlyNetIncome, BigDecimal otherMonthlyObligations,
            String employmentType, String employerName, Integer seniorityMonths,
            String kycLevelSnapshot, ApplicationStatus status,
            UUID preparedBy, Decision proposedDecision, UUID decidedBy, Decision decision,
            String decisionReason, BigDecimal approvedAmount, Integer approvedTermMonths,
            Instant createdAt, Instant submittedAt, Instant decidedAt) {

        public static ApplicationResponse from(LoanApplication a) {
            return new ApplicationResponse(a.getId(), a.getReference(), a.getCustomerId(), a.getProductId(),
                    a.getRequestedAmount(), a.getRequestedTermMonths(), a.getPurpose(),
                    a.getDisbursementAccountId(), a.getRepaymentAccountId(),
                    a.getMonthlyNetIncome(), a.getOtherMonthlyObligations(),
                    a.getEmploymentType(), a.getEmployerName(), a.getSeniorityMonths(),
                    a.getKycLevelSnapshot(), a.getStatus(), a.getPreparedBy(), a.getProposedDecision(),
                    a.getDecidedBy(), a.getDecision(), a.getDecisionReason(),
                    a.getApprovedAmount(), a.getApprovedTermMonths(),
                    a.getCreatedAt(), a.getSubmittedAt(), a.getDecidedAt());
        }
    }

    /** Vue d'un document joint. */
    public record DocumentResponse(
            UUID id, String docType, String filename, String contentType,
            long sizeBytes, String sha256, Instant uploadedAt) {

        public static DocumentResponse from(ApplicationDocument d) {
            return new DocumentResponse(d.getId(), d.getDocType().name(), d.getFilename(),
                    d.getContentType(), d.getSizeBytes(), d.getSha256(), d.getUploadedAt());
        }
    }
}
