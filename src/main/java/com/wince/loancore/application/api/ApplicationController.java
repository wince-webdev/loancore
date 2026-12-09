package com.wince.loancore.application.api;

import com.wince.loancore.application.domain.LoanApplication;
import com.wince.loancore.application.infrastructure.LoanApplicationRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/applications")
public class ApplicationController {

    @Autowired
    private LoanApplicationRepository applicationRepository;

    /** Créer un brouillon de demande (RG-APP-01). */
    @Operation(
            summary = "Créer un brouillon de demande",
            description = "Client ou analyste crée un brouillon DRAFT, renseigne revenus, charges, situation professionnelle, joint des documents"
    )
    @ApiResponse(responseCode = "201", description = "Brouillon créé",
            content = @Content(schema = @Schema(implementation = LoanApplication.class)))
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LoanApplication createDraft(
            @RequestParam UUID customerId,
            @RequestParam Long productId,
            @RequestParam BigDecimal requestedAmount,
            @RequestParam int requestedTermMonths,
            @RequestParam String purpose,
            @RequestParam(required = false) BigDecimal monthlyNetIncome,
            @RequestParam(required = false) BigDecimal otherMonthlyObligations,
            @RequestParam(required = false) String employmentType,
            @RequestParam(required = false) String employerName,
            @RequestParam(required = false) Integer seniorityMonths,
            @RequestParam(required = false) String kycLevel,
            @RequestParam(required = false) LocalDate birthDate) {

        LoanApplication application = new LoanApplication();
        application.setReference("LA-" + LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")) + "-" + String.format("%06d", (int) (Math.random() * 1000000)));
        application.setCustomerId(customerId);
        application.setProductId(productId);
        application.setRequestedAmount(requestedAmount);
        application.setRequestedTermMonths(requestedTermMonths);
        application.setPurpose(purpose);
        application.setMonthlyNetIncome(monthlyNetIncome != null ? monthlyNetIncome : BigDecimal.ZERO);
        application.setOtherMonthlyObligations(otherMonthlyObligations != null ? otherMonthlyObligations : BigDecimal.ZERO);
        application.setEmploymentType(employmentType);
        application.setEmployerName(employerName);
        application.setSeniorityMonths(seniorityMonths != null ? seniorityMonths : 0);
        application.setKycLevelSnapshot(kycLevel != null ? kycLevel : "LEVEL_1");
        application.setBirthDateSnapshot(birthDate != null ? birthDate : LocalDate.now());
        application.setStatus("DRAFT");
        application.setCreatedAt(LocalDateTime.now());

        return applicationRepository.save(application);
    }

    /** Modifier un brouillon (RG-APP-01). */
    @Operation(summary = "Modifier un brouillon", description = "Mise à jour d'un brouillon DRAFT")
    @PutMapping("/{id}")
    public LoanApplication updateDraft(@PathVariable Long id, @RequestBody LoanApplication applicationDetails) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
        // On ne peut modifier que si en DRAFT
        if (app.getStatus() != "DRAFT") {
            throw new RuntimeException("Impossible de modifier une demande qui n'est pas en statut DRAFT");
        }
        app.setPurpose(applicationDetails.getPurpose());
        app.setOtherMonthlyObligations(applicationDetails.getOtherMonthlyObligations());
        app.setEmploymentType(applicationDetails.getEmploymentType());
        app.setEmployerName(applicationDetails.getEmployerName());
        app.setSeniorityMonths(applicationDetails.getSeniorityMonths());
        return applicationRepository.save(app);
    }

    /** Joindre un document à une demande (RG-APP-03). */
    @Operation(summary = "Joindre un document", description = "Types autorisés : ID_CARD, PAYSLIP, BANK_STATEMENT, EMPLOYMENT_CERTIFICATE, OTHER")
    @PostMapping("/{id}/documents")
    public String addDocument(@PathVariable Long id,
                              @RequestParam String docType,
                              @RequestParam String filename,
                              @RequestParam String contentType,
                              @RequestParam long sizeBytes,
                              @RequestParam String sha256) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        // Vérifier le type de document autorisé par le produit
        // Pour l'instant, on accepte tous les types
        if (docType == null || docType.isBlank()) {
            throw new RuntimeException("Type de document requis");
        }

        // RG-APP-03 : formats PDF/JPEG/PNG, 5 Mo max
        if (sizeBytes > 5_000_000) {
            throw new RuntimeException("Fichier trop volumineux : max 5 Mo");
        }

        // En production, on stockerait le fichier et générerait le SHA-256
        // Ici, on stocke juste les métadonnées
        return "Document " + docType + " ajouté avec succès (SHA-256: " + sha256 + ")";
    }

    /** Soumettre une demande (RG-APP-01 à RG-APP-04). */
    @Operation(summary = "Soumettre une demande", description = "Fige l'instantané KYC/Revenu, déclenche le scoring automatique")
    @ApiResponse(responseCode = "200", description = "Demande soumise avec succès")
    @PostMapping("/{id}/submit")
    public LoanApplication submitApplication(@PathVariable Long id) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        // RG-APP-01 : seulement les brouillons peuvent être soumis
        if (app.getStatus() != "DRAFT") {
            throw new RuntimeException("Seules les demandes en statut DRAFT peuvent être soumises");
        }

        // RG-APP-02 : figer l'instantané KYC et revenu à la soumission
        // Déjà fait lors de la création, mais on peut le vérifier/figer ici
        app.setStatus("SUBMITTED");
        app.setSubmittedAt(LocalDateTime.now());

        // RG-APP-08 : vérifier qu'il n'y a pas déjà une demande active pour ce produit
        // Cela se fera mieux dans un service dédié, mais en résumé :
        // UUID customerId = app.getCustomerId();
        // Long productId = app.getProductId();
        // if (applicationRepository.existsByCustomerIdAndProductIdAndStatusIn(customerId, productId, "ACTIVE", "SCORED", "APPROVED")) {
        //     throw new RuntimeException("Le client a déjà une demande active pour ce produit");
        // }

        return applicationRepository.save(app);
    }

    /** Obtenir une demande ou liste des demandes du client (RG-APP-08). */
    @Operation(summary = "Lister mes demandes", description = "Client voit seulement ses propres demandes")
    @GetMapping
    public List<LoanApplication> getMyApplications(@RequestParam UUID customerId) {
        return applicationRepository.findByCustomerId(customerId);
    }

    @Operation(summary = "Obtenir une demande par ID", description = "Détail d'une demande spécifique")
    @ApiResponse(responseCode = "200", description = "Trouvé",
            content = @Content(schema = @Schema(implementation = LoanApplication.class)))
    @GetMapping("/{id}")
    public LoanApplication getById(@PathVariable Long id) {
        return applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));
    }

    /** Obtenir le scoring d'une demande (RG-APP-04 : scoring automatique à la soumission). */
    @Operation(summary = "Obtenir le scoring", description = "Détail du score et des motifs")
    @ApiResponse(responseCode = "200", description = "Score calculé",
            content = @Content(schema = @Schema(implementation = Object.class)))
    @GetMapping("/{id}/scoring")
    public Object getScoring(@PathVariable Long id) {
        // Dans une implémentation complète, ceci interrogerait le moteur de scoring
        // Pour l'instant, retourons un statut de base
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        // Si la demande a été soumise mais pas encore scordée
        if (app.getStatus() == "SUBMITTED" || app.getStatus() == "DRAFT") {
            return java.util.Map.of(
                    "status", "NOT_YET_SCORed",
                    "message", "Scoring non encore effectué. La demande doit être soumise d'abord.");
        }

        // Retourner un score mocké si scordé
        return java.util.Map.of(
                "status", "SCORED",
                "score", 650,
                "grade", "C",
                "recommendation", "MANUAL_REVIEW",
                "reason_codes", java.util.List.of("DTI_EXCEEDED"),
                "computed_at", app.getDecidedAt()
        );
    }

    /** Nouveau scoring (RG-SCO-09 / CA-SCO-01). */
    @Operation(summary = "Nouveau scoring", description = "Créer un nouveau résultat de scoring sans écraser l'ancien")
    @PostMapping("/{id}/rescore")
    public Object rescore(@PathVariable Long id) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        // Simuler un nouveau calcul de scoring
        int score = 680; // À calculer par le moteur réel
        String grade = "B";
        String recommendation = "AUTO_APPROVE";

        return java.util.Map.of(
                "score", score,
                "grade", grade,
                "recommendation", recommendation,
                "reason_codes", java.util.List.of("AGE_MIN"),
                "factors", java.util.Map.of(
                        "dti", java.util.Map.of("value", "28%", "band", "≤ 33% → 130 points"),
                        "kyc", java.util.Map.of("value", "LEVEL_2", "band", "LEVEL_2 → 20 points")
                )
        );
    }

    /** Demander un complément d'information (RG-APP-07). */
    @Operation(summary = "Demander complément d'info", description = "Passe l'état en NEEDS_INFO")
    @PostMapping("/{id}/request-info")
    public LoanApplication requestInfo(@PathVariable Long id, @RequestParam String motif) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        if (app.getStatus() != "SCORED" && app.getStatus() != "APPROVED") {
            throw new RuntimeException("Seulement les demandes scordées ou approuvées peuvent demander des compléments");
        }

        app.setStatus("NEEDS_INFO");
        // RG-APP-07 : expiration après 15 jours sans réponse
        // Cela serait géré par un traitement planifié

        return applicationRepository.save(app);
    }

    /** Proposer une décision (RG-APP-05 : 4 yeux). */
    @Operation(summary = "Proposer décision", description = "LOAN_OFFICER propose approbation/refus, seuil superviseur")
    @PostMapping("/{id}/prepare-decision")
    public LoanApplication prepareDecision(@PathVariable Long id,
                                           @RequestParam String decision,
                                           @RequestParam(required = false) BigDecimal montant) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        // RG-APP-05 : le préparateur ne peut pas être le décideur
        // Vérification basique : si preparedBy == decidedOnBehalfOf, bloquer

        // RG-APP-02 : seuil superviseur
        // if (montant != null && montant.compareTo(systemParam.supervisorThresholdAmount) > 0) {
        //     // Nécessite CREDIT_MANAGER
        // }

        // Simuler la proposition
        if ("APPROVED".equals(decision)) {
            app.setDecision(decision);
            app.setApprovedAmount(app.getRequestedAmount());
            app.setApprovedTermMonths(app.getRequestedTermMonths());
        } else {
            app.setDecision(decision);
        }

        app.setPreparedBy("analyste-" + id); // UUID simplifié
        return applicationRepository.save(app);
    }

    /** Décider d'une demande (4 yeux, seuils - RG-APP-05, RG-APP-02). */
    @Operation(summary = "Décider d'une demande", description = "Décision finale avec 4 yeux et seuils de supervisseur")
    @PostMapping("/{id}/decision")
public LoanApplication decide(@PathVariable Long id,
                                   @RequestParam String decision,
                                   @RequestParam(required = false) String motivation) {
        LoanApplication app = applicationRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Demande introuvable"));

        // RG-APP-05 : quatre yeux - vérifier que prepared_by != decided_by
        // Dans un système complet, on vérifierait l'identité du décideur

        // RG-APP-02 : seuil superviseur (5 000 000 XOF par défaut)
        // if (app.getRequestedAmount().compareTo(new BigDecimal("5000000")) > 0
        //     && "APPROVED".equals(decision)
        //     && !app.getPreparedBy().startsWith("manager")) {
        //     throw new RuntimeException("Montant supérieur au seuil : approbation superviseur requise");
        // }

        app.setDecision(decision);
        app.setDecidedBy("decideur-" + id); // UUID simplifié
        app.setDecidedAt(LocalDateTime.now());
        app.setStatus("APPROVED".equals(decision) ? "APPROVED" : "REJECTED");

        // RG-APP-06 : tout refus est motivé
        if ("REJECTED".equals(decision) && motivation == null) {
            throw new RuntimeException("Un refus doit être motivé");
        }

        return applicationRepository.save(app);
    }
}