package com.wince.loancore.scoring.application;

import com.wince.loancore.scoring.domain.ScorecardVersion;
import com.wince.loancore.scoring.infrastructure.ScorecardVersionRepository;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Gestion des versions de grille (RG-SCO-02) : une seule ACTIVE ;
 * activer une version archive l'ancienne, sans toucher aux résultats
 * déjà calculés (CA-SCO-03).
 */
@Service
@Transactional
public class ScorecardService {

    private final ScorecardVersionRepository repository;
    private final Clock clock;

    public ScorecardService(ScorecardVersionRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Toutes les versions, la plus récente d'abord. */
    @Transactional(readOnly = true)
    public List<ScorecardVersion> list() {
        return repository.findAllByOrderByVersionDesc();
    }

    /** Version ACTIVE courante (échec net si aucune : configuration cassée). */
    @Transactional(readOnly = true)
    public ScorecardVersion active() {
        return repository.findByStatus(ScorecardVersion.Status.ACTIVE)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                        "Aucune grille de scoring ACTIVE configurée."));
    }

    /** Crée une nouvelle version DRAFT (numéro = max + 1) après validation du JSON. */
    public ScorecardVersion createDraft(String definitionJson, UUID createdBy, ObjectMapper mapper) {
        // Validation structurelle complète (tous les facteurs présents).
        com.wince.loancore.scoring.domain.ScorecardDefinition.parse(definitionJson, mapper);
        int nextVersion = repository.findAllByOrderByVersionDesc().stream()
                .mapToInt(ScorecardVersion::getVersion).max().orElse(0) + 1;
        ScorecardVersion version = new ScorecardVersion();
        version.setVersion(nextVersion);
        version.setDefinition(definitionJson);
        version.setCreatedBy(createdBy);
        return repository.save(version);
    }

    /** Active une version et archive l'ancienne ACTIVE. */
    public ScorecardVersion activate(UUID id) {
        ScorecardVersion target = repository.findById(id)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Version de grille introuvable : " + id));
        repository.findByStatus(ScorecardVersion.Status.ACTIVE)
                .filter(current -> !current.getId().equals(id))
                .ifPresent(current -> {
                    current.setStatus(ScorecardVersion.Status.ARCHIVED);
                    repository.save(current);
                });
        target.setStatus(ScorecardVersion.Status.ACTIVE);
        target.setActivatedAt(clock.instant());
        return repository.save(target);
    }
}
