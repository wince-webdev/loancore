package com.wince.loancore.scoring.api;

import com.wince.loancore.scoring.application.ScorecardService;
import com.wince.loancore.scoring.domain.ScorecardVersion;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/**
 * Administration des grilles de scoring (RG-SCO-02) — ADMIN uniquement.
 * Activer une version archive l'ancienne ; les résultats déjà calculés
 * restent liés à leur version (CA-SCO-03).
 */
@RestController
@RequestMapping("/api/v1/admin/scorecards")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin — grilles de scoring", description = "Versions de grille (RG-SCO-02)")
public class ScorecardController {

    private final ScorecardService service;
    private final ObjectMapper objectMapper;

    public ScorecardController(ScorecardService service, ObjectMapper objectMapper) {
        this.service = service;
        this.objectMapper = objectMapper;
    }

    public record CreateScorecardRequest(
            @jakarta.validation.constraints.NotNull(message = "La définition JSON est obligatoire")
            tools.jackson.databind.JsonNode definition) {
    }

    public record ScorecardResponse(UUID id, int version, String status, Instant createdAt, Instant activatedAt) {
        static ScorecardResponse from(ScorecardVersion v) {
            return new ScorecardResponse(v.getId(), v.getVersion(), v.getStatus().name(),
                    v.getCreatedAt(), v.getActivatedAt());
        }
    }

    @Operation(summary = "Lister les versions de grille")
    @GetMapping
    public List<ScorecardResponse> list() {
        return service.list().stream().map(ScorecardResponse::from).toList();
    }

    @Operation(summary = "Créer une nouvelle version (DRAFT)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ScorecardResponse create(Authentication auth, @RequestBody CreateScorecardRequest req) {
        UUID actorId = auth != null && auth.getPrincipal() instanceof Jwt jwt
                ? UUID.fromString(jwt.getSubject()) : null;
        return ScorecardResponse.from(service.createDraft(req.definition().toString(), actorId, objectMapper));
    }

    @Operation(summary = "Activer une version", description = "Archive l'ancienne version ACTIVE")
    @PostMapping("/{id}/activate")
    public ScorecardResponse activate(@PathVariable UUID id) {
        return ScorecardResponse.from(service.activate(id));
    }
}
