package com.wince.loancore.application.api;

import com.wince.loancore.application.application.ApplicationService;
import com.wince.loancore.application.application.ApplicationService.Actor;
import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.domain.DocumentType;
import com.wince.loancore.scoring.infrastructure.ScoringResultRepository;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * API demandes de crédit (catalogue §9.1) — le client est toujours tiré
 * du JWT (`sub`), jamais du corps ni d'un paramètre : un CUSTOMER ne peut
 * rien demander au nom d'un autre (§6, RG-AUTH-03).
 */
@RestController
@RequestMapping("/api/v1/applications")
@Tag(name = "Demandes", description = "Dossier de crédit : création, documents, workflow, décision")
public class ApplicationController {

    private final ApplicationService service;
    private final ScoringResultRepository scoringResults;
    private final com.wince.loancore.scoring.service.ScoringService scoringService;

    public ApplicationController(ApplicationService service, ScoringResultRepository scoringResults,
                                 com.wince.loancore.scoring.service.ScoringService scoringService) {
        this.service = service;
        this.scoringResults = scoringResults;
        this.scoringService = scoringService;
    }

    @Operation(summary = "Créer un brouillon", description = "CUSTOMER uniquement (RG-APP-01)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApplicationDtos.ApplicationResponse create(Authentication auth,
                                                      @Valid @RequestBody ApplicationDtos.CreateApplicationRequest req) {
        return service.createDraft(actor(auth), req);
    }

    @Operation(summary = "Modifier un brouillon / compléter un dossier NEEDS_INFO")
    @PutMapping("/{id}")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApplicationDtos.ApplicationResponse update(Authentication auth, @PathVariable UUID id,
                                                      @Valid @RequestBody ApplicationDtos.UpdateApplicationRequest req) {
        return service.updateDraft(actor(auth), id, req);
    }

    @Operation(summary = "Joindre un document",
            description = "PDF/JPEG/PNG, 5 Mo max, haché SHA-256 (RG-APP-03, CA-APP-03)")
    @PostMapping(value = "/{id}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApplicationDtos.DocumentResponse addDocument(Authentication auth, @PathVariable UUID id,
                                                        @RequestParam DocumentType docType,
                                                        @RequestPart MultipartFile file) {
        return service.addDocument(actor(auth), id, docType, file);
    }

    @Operation(summary = "Lister les documents d'une demande")
    @GetMapping("/{id}/documents")
    public List<ApplicationDtos.DocumentResponse> documents(Authentication auth, @PathVariable UUID id) {
        return service.listDocuments(actor(auth), id);
    }

    @Operation(summary = "Soumettre la demande",
            description = "Fige l'instantané KYC (FinCore) et déclenche le workflow ; le scoring automatique arrive en L4")
    @PostMapping("/{id}/submit")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ApplicationDtos.ApplicationResponse submit(Authentication auth, @PathVariable UUID id) {
        return service.submit(actor(auth), id);
    }

    @Operation(summary = "Lister les demandes",
            description = "CUSTOMER : les siennes ; personnel : toutes (filtre statut optionnel)")
    @GetMapping
    public List<ApplicationDtos.ApplicationResponse> list(Authentication auth,
                                                          @RequestParam(required = false) ApplicationStatus status) {
        return service.listFor(actor(auth), status);
    }

    @Operation(summary = "Détail d'une demande",
            description = "Un CUSTOMER ne voit jamais le dossier d'un autre (404, §6)")
    @GetMapping("/{id}")
    public ApplicationDtos.ApplicationResponse getOne(Authentication auth, @PathVariable UUID id) {
        return service.getFor(actor(auth), id);
    }

    @Operation(summary = "Détail du scoring",
            description = "Dernier résultat immuable ; 404 tant que le scoring L4 n'a pas tourné")
    @GetMapping("/{id}/scoring")
    public ScoringView scoring(Authentication auth, @PathVariable UUID id) {
        service.getFor(actor(auth), id); // contrôle d'appartenance / de rôle
        var result = scoringResults.findFirstByApplicationIdOrderByComputedAtDesc(id)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Aucun résultat de scoring pour cette demande."));
        return new ScoringView(result.getId(), result.getScore(), result.getGrade(),
                result.getRecommendation(), result.getReasonCodes(), result.getKnockouts(),
                result.getComputedAt());
    }

    @Operation(summary = "Relancer le scoring",
            description = "Crée un nouveau résultat immuable sans écraser l'ancien (RG-SCO-07)")
    @PostMapping("/{id}/rescore")
    @PreAuthorize("hasAnyRole('LOAN_OFFICER','CREDIT_MANAGER')")
    public ScoringView rescore(Authentication auth, @PathVariable UUID id) {
        service.getFor(actor(auth), id); // contrôle d'appartenance / de rôle
        var run = scoringService.rescore(id);
        var r = run.result();
        return new ScoringView(r.getId(), r.getScore(), r.getGrade(), r.getRecommendation(),
                r.getReasonCodes(), r.getKnockouts(), r.getComputedAt());
    }

    @Operation(summary = "Prendre en charge une demande soumise (revue manuelle)")
    @PostMapping("/{id}/start-review")
    @PreAuthorize("hasAnyRole('LOAN_OFFICER','CREDIT_MANAGER')")
    public ApplicationDtos.ApplicationResponse startReview(Authentication auth, @PathVariable UUID id) {
        return service.startReview(actor(auth), id);
    }

    @Operation(summary = "Demander un complément d'information", description = "Réponse attendue sous 15 jours (RG-APP-07)")
    @PostMapping("/{id}/request-info")
    @PreAuthorize("hasAnyRole('LOAN_OFFICER','CREDIT_MANAGER')")
    public ApplicationDtos.ApplicationResponse requestInfo(
            Authentication auth, @PathVariable UUID id,
            @Valid @RequestBody ApplicationDtos.RequestInfoRequest req) {
        return service.requestInfo(actor(auth), id, req.reason());
    }

    @Operation(summary = "Proposer une décision", description = "Prépare la décision (prepared_by) — RG-APP-05")
    @PostMapping("/{id}/prepare-decision")
    @PreAuthorize("hasAnyRole('LOAN_OFFICER','CREDIT_MANAGER')")
    public ApplicationDtos.ApplicationResponse prepareDecision(
            Authentication auth, @PathVariable UUID id,
            @Valid @RequestBody ApplicationDtos.PrepareDecisionRequest req) {
        return service.prepareDecision(actor(auth), id, req);
    }

    @Operation(summary = "Décider",
            description = "Quatre-yeux : le décideur ne peut pas être le préparateur ; seuil superviseur au-delà de 5 000 000 XOF (RG-APP-05)")
    @PostMapping("/{id}/decision")
    @PreAuthorize("hasAnyRole('LOAN_OFFICER','CREDIT_MANAGER')")
    public ApplicationDtos.ApplicationResponse decide(
            Authentication auth, @PathVariable UUID id,
            @Valid @RequestBody ApplicationDtos.DecisionRequest req) {
        return service.decide(actor(auth), id, req);
    }

    /** Vue du dernier résultat de scoring (immuable). */
    public record ScoringView(java.util.UUID id, int score, String grade, String recommendation,
                              String reasonCodes, String knockouts, java.time.Instant computedAt) {
    }

    /** `sub` = UUID utilisateur FinCore ; rôle depuis l'autorité `ROLE_*`. */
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
