package com.wince.loancore.application.application;

import com.wince.loancore.admin.infrastructure.SystemParamRepository;
import com.wince.loancore.application.api.ApplicationDtos.ApplicationResponse;
import com.wince.loancore.application.api.ApplicationDtos.CreateApplicationRequest;
import com.wince.loancore.application.api.ApplicationDtos.DecisionRequest;
import com.wince.loancore.application.api.ApplicationDtos.DocumentResponse;
import com.wince.loancore.application.api.ApplicationDtos.PrepareDecisionRequest;
import com.wince.loancore.application.api.ApplicationDtos.UpdateApplicationRequest;
import com.wince.loancore.application.domain.ApplicationDocument;
import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.domain.Decision;
import com.wince.loancore.application.domain.DocumentType;
import com.wince.loancore.application.domain.LoanApplication;
import com.wince.loancore.application.infrastructure.ApplicationDocumentRepository;
import com.wince.loancore.application.infrastructure.LoanApplicationRepository;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.integration.domain.CoreBankingGateway;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Workflow de demande de crédit (F-L4, RG-APP-01..09).
 *
 * <p>RG-INT-04 : les appels FinCore (vérification des comptes, instantané
 * KYC) sont faits <strong>hors transaction</strong> ; les écritures sont
 * regroupées dans des unités {@link TransactionTemplate} explicites.</p>
 *
 * <p>Le scoring automatique (SUBMITTED → SCORED, F-L5) est branché en L4
 * via {@link #applyScoringOutcome} ; en L3, un officier peut prendre le
 * relais manuel ({@link #startReview}).</p>
 */
@Service
public class ApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ApplicationService.class);
    private static final long MAX_DOCUMENT_BYTES = 5_000_000L;
    private static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("application/pdf", "image/jpeg", "image/png");

    /** Acteur authentifié (extrait du JWT par le contrôleur). */
    public record Actor(UUID id, String role) {
    }

    private final LoanApplicationRepository applications;
    private final ApplicationDocumentRepository documents;
    private final ProductRepository products;
    private final SystemParamRepository systemParams;
    private final CoreBankingGateway coreBanking;
    private final AuditWriter audit;
    private final Clock clock;
    private final Path documentsPath;
    private final TransactionTemplate tx;

    public ApplicationService(LoanApplicationRepository applications,
                              ApplicationDocumentRepository documents,
                              ProductRepository products,
                              SystemParamRepository systemParams,
                              CoreBankingGateway coreBanking,
                              AuditWriter audit,
                              Clock clock,
                              PlatformTransactionManager transactionManager,
                              @Value("${loancore.storage.documents-path:./storage/documents}") String documentsPath) {
        this.applications = applications;
        this.documents = documents;
        this.products = products;
        this.systemParams = systemParams;
        this.coreBanking = coreBanking;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
        this.documentsPath = Path.of(documentsPath);
    }

    // ── Création / édition ─────────────────────────────────────────────

    /** RG-APP-01 : brouillon ; comptes vérifiés via FinCore s'ils sont renseignés. */
    public ApplicationResponse createDraft(Actor customer, CreateApplicationRequest req) {
        Product product = activeProduct(req.productId());
        checkProductBounds(product, req.requestedAmount(), req.requestedTermMonths());
        verifyAccount(customer.id(), req.disbursementAccountId(), product, "décaissement");
        verifyAccount(customer.id(), req.repaymentAccountId(), product, "remboursement");

        return tx.execute(status -> {
            LoanApplication app = new LoanApplication();
            app.setReference(nextReference());
            app.setCustomerId(customer.id());
            app.setProductId(product.getId());
            app.setRequestedAmount(req.requestedAmount());
            app.setRequestedTermMonths(req.requestedTermMonths());
            app.setPurpose(req.purpose());
            app.setDisbursementAccountId(req.disbursementAccountId());
            app.setRepaymentAccountId(req.repaymentAccountId());
            app.setMonthlyNetIncome(req.monthlyNetIncome());
            app.setOtherMonthlyObligations(req.otherMonthlyObligations());
            app.setEmploymentType(req.employmentType());
            app.setEmployerName(req.employerName());
            app.setSeniorityMonths(req.seniorityMonths());
            app.setStatus(ApplicationStatus.DRAFT);
            app.setCreatedAt(clock.instant());
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_CREATED", customer.id(), customer.role(),
                    "LoanApplication", saved.getId(), jsonRef(saved));
            return ApplicationResponse.from(saved);
        });
    }

    /** RG-APP-02 : seules les demandes éditables (DRAFT / NEEDS_INFO) sont modifiables. */
    public ApplicationResponse updateDraft(Actor customer, UUID id, UpdateApplicationRequest req) {
        LoanApplication app = ownedByCustomer(customer, id);
        if (!app.isEditableByCustomer()) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "La demande " + app.getReference() + " n'est plus modifiable (statut " + app.getStatus() + ").");
        }
        Product product = activeProduct(app.getProductId());
        if (req.requestedAmount() != null || req.requestedTermMonths() != null) {
            BigDecimal amount = req.requestedAmount() != null ? req.requestedAmount() : app.getRequestedAmount();
            int term = req.requestedTermMonths() != null ? req.requestedTermMonths() : app.getRequestedTermMonths();
            checkProductBounds(product, amount, term);
            app.setRequestedAmount(amount);
            app.setRequestedTermMonths(term);
        }
        if (req.disbursementAccountId() != null) {
            verifyAccount(customer.id(), req.disbursementAccountId(), product, "décaissement");
            app.setDisbursementAccountId(req.disbursementAccountId());
        }
        if (req.repaymentAccountId() != null) {
            verifyAccount(customer.id(), req.repaymentAccountId(), product, "remboursement");
            app.setRepaymentAccountId(req.repaymentAccountId());
        }
        if (req.purpose() != null) app.setPurpose(req.purpose());
        if (req.monthlyNetIncome() != null) app.setMonthlyNetIncome(req.monthlyNetIncome());
        if (req.otherMonthlyObligations() != null) app.setOtherMonthlyObligations(req.otherMonthlyObligations());
        if (req.employmentType() != null) app.setEmploymentType(req.employmentType());
        if (req.employerName() != null) app.setEmployerName(req.employerName());
        if (req.seniorityMonths() != null) app.setSeniorityMonths(req.seniorityMonths());
        if (app.getStatus() == ApplicationStatus.NEEDS_INFO) {
            app.setNeedsInfoAt(null);
        }
        return tx.execute(status -> {
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_UPDATED", customer.id(), customer.role(),
                    "LoanApplication", saved.getId(), jsonRef(saved));
            return ApplicationResponse.from(saved);
        });
    }

    // ── Documents (RG-APP-03) ──────────────────────────────────────────

    /** Joint un document : type/​format/​taille validés, contenu haché SHA-256 et stocké. */
    public DocumentResponse addDocument(Actor customer, UUID id, DocumentType docType, MultipartFile file) {
        LoanApplication app = ownedByCustomer(customer, id);
        if (!app.isEditableByCustomer()) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Documents acceptés uniquement sur un brouillon ou une demande en NEEDS_INFO.");
        }
        if (file == null || file.isEmpty()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED, "Le fichier est vide.");
        }
        if (file.getSize() > MAX_DOCUMENT_BYTES) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Fichier trop volumineux : 5 Mo maximum (reçu " + file.getSize() + " octets).");
        }
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase())) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Format refusé : PDF, JPEG ou PNG uniquement (reçu " + contentType + ").");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED, "Lecture du fichier impossible.");
        }
        String sha256 = sha256Hex(bytes);
        String filename = sanitize(file.getOriginalFilename());
        Path target = documentsPath.resolve(id.toString()).resolve(sha256 + "-" + filename);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                    "Stockage du document impossible.");
        }
        return tx.execute(status -> {
            ApplicationDocument doc = new ApplicationDocument();
            doc.setApplicationId(id);
            doc.setDocType(docType);
            doc.setFilename(filename);
            doc.setContentType(contentType);
            doc.setSizeBytes(file.getSize());
            doc.setSha256(sha256);
            doc.setStoragePath(target.toString());
            doc.setUploadedAt(clock.instant());
            ApplicationDocument saved = documents.save(doc);
            audit.write("APPLICATION_DOCUMENT_ADDED", customer.id(), customer.role(),
                    "LoanApplication", id, "{\"sha256\":\"" + sha256 + "\",\"docType\":\"" + docType + "\"}");
            return DocumentResponse.from(saved);
        });
    }

    public List<DocumentResponse> listDocuments(Actor actor, UUID id) {
        LoanApplication app = visibleTo(actor, id);
        return documents.findByApplicationIdOrderByUploadedAtAsc(app.getId()).stream()
                .map(DocumentResponse::from).toList();
    }

    // ── Soumission (RG-APP-02/04/08, RG-PRD-03) ───────────────────────

    /**
     * Soumet : fige l'instantané KYC/naissance depuis FinCore, vérifie le
     * niveau KYC minimal du produit, puis passe en SUBMITTED.
     * Le scoring (F-L5/L4) prend le relais ensuite.
     */
    public ApplicationResponse submit(Actor customer, UUID id) {
        LoanApplication app = ownedByCustomer(customer, id);
        boolean resubmittingAfterInfo = app.getStatus() == ApplicationStatus.NEEDS_INFO;
        if (app.getStatus() != ApplicationStatus.DRAFT && !resubmittingAfterInfo) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Seule une demande DRAFT (ou NEEDS_INFO après complément) peut être soumise.");
        }
        Product product = activeProduct(app.getProductId());
        if (app.getDisbursementAccountId() == null || app.getRepaymentAccountId() == null) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Les comptes de décaissement et de remboursement sont obligatoires pour soumettre.");
        }
        verifyAccount(customer.id(), app.getDisbursementAccountId(), product, "décaissement");
        verifyAccount(customer.id(), app.getRepaymentAccountId(), product, "remboursement");

        CoreBankingGateway.CustomerSnapshot snapshot = coreBanking.findCustomer(customer.id())
                .orElseThrow(() -> new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Client introuvable côté FinCore : " + customer.id()));
        if (kycRank(snapshot.kycLevel()) < kycRank(product.getMinKycLevel())) {
            throw new LoanCoreException(ErrorCode.KYC_LEVEL_INSUFFICIENT,
                    "Niveau KYC " + snapshot.kycLevel() + " insuffisant pour le produit "
                            + product.getCode() + " (minimum " + product.getMinKycLevel() + ").",
                    Map.of("requiredKycLevel", product.getMinKycLevel(), "actualKycLevel", snapshot.kycLevel()));
        }

        try {
            return tx.execute(status -> {
                LoanApplication fresh = applications.findById(id).orElseThrow();
                if (applications.existsByCustomerIdAndProductIdAndStatusIn(
                        fresh.getCustomerId(), fresh.getProductId(), ApplicationStatus.activeStatuses())
                        && fresh.getStatus() == ApplicationStatus.DRAFT) {
                    throw new LoanCoreException(ErrorCode.ACTIVE_APPLICATION_EXISTS,
                            "Vous avez déjà une demande active pour ce produit.");
                }
                fresh.setKycLevelSnapshot(snapshot.kycLevel());
                fresh.setBirthDateSnapshot(snapshot.birthDate());
                if (resubmittingAfterInfo) {
                    fresh.transitionTo(ApplicationStatus.UNDER_REVIEW);
                    fresh.setNeedsInfoAt(null);
                } else {
                    fresh.transitionTo(ApplicationStatus.SUBMITTED);
                    fresh.setSubmittedAt(clock.instant());
                }
                LoanApplication saved = applications.save(fresh);
                audit.write("APPLICATION_SUBMITTED", customer.id(), customer.role(),
                        "LoanApplication", saved.getId(), jsonRef(saved));
                return ApplicationResponse.from(saved);
            });
        } catch (DataIntegrityViolationException ex) {
            // Backstop base (index partiel V4) : course entre deux soumissions.
            throw new LoanCoreException(ErrorCode.ACTIVE_APPLICATION_EXISTS,
                    "Vous avez déjà une demande active pour ce produit.");
        }
    }

    // ── Instruction & décision (RG-APP-05/06) ──────────────────────────

    /** Prise en charge manuelle d'une demande soumise (-mode dégradé L4 inclus). */
    public ApplicationResponse startReview(Actor officer, UUID id) {
        return tx.execute(status -> {
            LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
            app.transitionTo(ApplicationStatus.UNDER_REVIEW);
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_REVIEW_STARTED", officer.id(), officer.role(),
                    "LoanApplication", saved.getId(), jsonRef(saved));
            return ApplicationResponse.from(saved);
        });
    }

    /** RG-APP-07 : demande de complément — réponse attendue sous 15 jours. */
    public ApplicationResponse requestInfo(Actor officer, UUID id, String reason) {
        return tx.execute(status -> {
            LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
            app.transitionTo(ApplicationStatus.NEEDS_INFO);
            app.setNeedsInfoAt(clock.instant());
            app.setDecisionReason("Complément demandé : " + reason);
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_NEEDS_INFO", officer.id(), officer.role(),
                    "LoanApplication", saved.getId(),
                    "{\"reason\":\"" + escape(reason) + "\"}");
            return ApplicationResponse.from(saved);
        });
    }

    /** L'officier propose une décision ; il ne pourra pas la valider lui-même. */
    public ApplicationResponse prepareDecision(Actor officer, UUID id, PrepareDecisionRequest req) {
        return tx.execute(status -> {
            LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
            if (app.getStatus() != ApplicationStatus.UNDER_REVIEW
                    && app.getStatus() != ApplicationStatus.SCORED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Préparation possible uniquement en UNDER_REVIEW ou SCORED (statut actuel : "
                                + app.getStatus() + ").");
            }
            app.setPreparedBy(officer.id());
            app.setProposedDecision(req.proposedDecision());
            app.setProposedAmount(req.proposedAmount() != null ? req.proposedAmount() : app.getRequestedAmount());
            app.setProposedTermMonths(req.proposedTermMonths() != null
                    ? req.proposedTermMonths() : app.getRequestedTermMonths());
            if (req.reason() != null) {
                app.setDecisionReason(req.reason());
            }
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_DECISION_PREPARED", officer.id(), officer.role(),
                    "LoanApplication", saved.getId(),
                    "{\"proposedDecision\":\"" + req.proposedDecision() + "\"}");
            return ApplicationResponse.from(saved);
        });
    }

    /**
     * Décision finale : quatre-yeux (décideur ≠ préparateur) et seuil
     * superviseur (montant approuvé > seuil ⇒ CREDIT_MANAGER requis).
     */
    public ApplicationResponse decide(Actor actor, UUID id, DecisionRequest req) {
        // RG-APP-06 : double garde (validation DTO + service + contrainte DB).
        if (req.decision() == Decision.REJECTED
                && (req.decisionReason() == null || req.decisionReason().isBlank())) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Un refus doit être motivé (decisionReason obligatoire).");
        }
        return tx.execute(status -> {
            LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
            if (app.getStatus() != ApplicationStatus.UNDER_REVIEW
                    && app.getStatus() != ApplicationStatus.SCORED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Décision impossible depuis le statut " + app.getStatus() + ".");
            }
            if (app.getPreparedBy() != null && app.getPreparedBy().equals(actor.id())) {
                throw new LoanCoreException(ErrorCode.SEPARATION_OF_DUTIES_VIOLATION,
                        "Vous avez préparé cette décision : un autre officier doit la valider (quatre-yeux).");
            }
            BigDecimal approvedAmount = req.approvedAmount() != null
                    ? req.approvedAmount() : app.getRequestedAmount();
            int approvedTerm = req.approvedTermMonths() != null
                    ? req.approvedTermMonths() : app.getRequestedTermMonths();
            if (req.decision() == Decision.APPROVED) {
                BigDecimal threshold = systemParams.decimalValue("supervisor_threshold_amount")
                        .orElse(new BigDecimal("5000000"));
                if (approvedAmount.compareTo(threshold) > 0 && !"CREDIT_MANAGER".equals(actor.role())) {
                    throw new LoanCoreException(ErrorCode.SUPERVISOR_APPROVAL_REQUIRED,
                            "Montant supérieur au seuil superviseur (" + threshold
                                    + ") : un CREDIT_MANAGER doit décider.");
                }
                Product product = activeProduct(app.getProductId());
                checkProductBounds(product, approvedAmount, approvedTerm);
            }
            app.setDecidedBy(actor.id());
            app.setDecision(req.decision());
            app.setDecisionReason(req.decisionReason());
            if (req.decision() == Decision.APPROVED) {
                app.setApprovedAmount(approvedAmount);
                app.setApprovedTermMonths(approvedTerm);
            }
            app.setDecidedAt(clock.instant());
            app.transitionTo(req.decision() == Decision.APPROVED
                    ? ApplicationStatus.APPROVED : ApplicationStatus.REJECTED);
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_DECIDED_" + req.decision(), actor.id(), actor.role(),
                    "LoanApplication", saved.getId(),
                    "{\"decision\":\"" + req.decision() + "\"}");
            return ApplicationResponse.from(saved);
        });
    }

    // ── Point d'entrée scoring L4 ──────────────────────────────────────

    /**
     * Applique le résultat du moteur de scoring (branché en L4, F-L5) :
     * AUTO_APPROVE → APPROVED, AUTO_REJECT → AUTO_REJECTED, sinon UNDER_REVIEW.
     */
    public ApplicationResponse applyScoringOutcome(UUID id, String recommendation) {
        return tx.execute(status -> {
            LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
            app.transitionTo(ApplicationStatus.SCORED);
            ApplicationStatus target = switch (recommendation) {
                case "AUTO_APPROVE" -> ApplicationStatus.APPROVED;
                case "AUTO_REJECT" -> ApplicationStatus.AUTO_REJECTED;
                default -> ApplicationStatus.UNDER_REVIEW;
            };
            app.transitionTo(target);
            if (target == ApplicationStatus.APPROVED) {
                app.setDecision(Decision.APPROVED);
                app.setApprovedAmount(app.getRequestedAmount());
                app.setApprovedTermMonths(app.getRequestedTermMonths());
                app.setDecidedAt(clock.instant());
                app.setDecisionReason("Auto-approbation scoring");
            }
            LoanApplication saved = applications.save(app);
            audit.write("APPLICATION_SCORED_" + recommendation, null, "SYSTEM",
                    "LoanApplication", saved.getId(), "{\"recommendation\":\"" + recommendation + "\"}");
            return ApplicationResponse.from(saved);
        });
    }

    // ── Lectures & expiration ──────────────────────────────────────────

    public ApplicationResponse getFor(Actor actor, UUID id) {
        return ApplicationResponse.from(visibleTo(actor, id));
    }

    public List<ApplicationResponse> listFor(Actor actor, ApplicationStatus statusFilter) {
        boolean staff = Set.of("LOAN_OFFICER", "CREDIT_MANAGER", "AUDITOR", "ADMIN").contains(actor.role());
        List<LoanApplication> apps = staff
                ? applications.findAllFiltered(statusFilter)
                : applications.findByCustomerIdOrderByCreatedAtDesc(actor.id());
        return apps.stream().map(ApplicationResponse::from).toList();
    }

    /** RG-APP-07 : NEEDS_INFO sans réponse depuis 15 jours → EXPIRED. Idempotent. */
    public int expireStaleNeedsInfo() {
        Instant cutoff = clock.instant().minus(Duration.ofDays(15));
        List<LoanApplication> stale = applications.findByStatusAndNeedsInfoAtBefore(
                ApplicationStatus.NEEDS_INFO, cutoff);
        stale.forEach(app -> {
            app.transitionTo(ApplicationStatus.EXPIRED);
            applications.save(app);
        });
        if (!stale.isEmpty()) {
            log.info("NEEDS_INFO expirées : {}", stale.size());
        }
        return stale.size();
    }

    // ── Helpers ────────────────────────────────────────────────────────

    private LoanApplication ownedByCustomer(Actor customer, UUID id) {
        LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
        if (!app.getCustomerId().equals(customer.id())) {
            // 404 (jamais 403) : on ne révèle pas l'existence du dossier (§6).
            throw notFound(id);
        }
        return app;
    }

    private LoanApplication visibleTo(Actor actor, UUID id) {
        LoanApplication app = applications.findById(id).orElseThrow(() -> notFound(id));
        boolean staff = Set.of("LOAN_OFFICER", "CREDIT_MANAGER", "AUDITOR", "ADMIN").contains(actor.role());
        if (!staff && !app.getCustomerId().equals(actor.id())) {
            throw notFound(id);
        }
        return app;
    }

    private LoanCoreException notFound(UUID id) {
        return new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                "Demande introuvable : " + id);
    }

    private Product activeProduct(Long productId) {
        Product p = products.findById(productId)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Produit introuvable : " + productId));
        if (!p.isActive()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le produit " + p.getCode() + " n'est plus commercialisé.");
        }
        return p;
    }

    private void checkProductBounds(Product p, BigDecimal amount, int term) {
        if (amount.compareTo(p.getMinAmount()) < 0 || amount.compareTo(p.getMaxAmount()) > 0) {
            throw new LoanCoreException(ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "Le montant " + amount + " est hors des bornes du produit " + p.getCode()
                            + " [" + p.getMinAmount() + " ; " + p.getMaxAmount() + "].",
                    Map.of("minAmount", p.getMinAmount(), "maxAmount", p.getMaxAmount()));
        }
        if (term < p.getMinTermMonths() || term > p.getMaxTermMonths()) {
            throw new LoanCoreException(ErrorCode.TERM_OUT_OF_RANGE,
                    "La durée " + term + " mois est hors des bornes du produit " + p.getCode()
                            + " [" + p.getMinTermMonths() + " ; " + p.getMaxTermMonths() + "] mois.");
        }
    }

    /** RG-APP-01 : compte FinCore appartenant au client, ACTIVE, devise du produit. */
    private void verifyAccount(UUID customerId, UUID accountId, Product product, String roleLabel) {
        if (accountId == null) {
            return; // vérifié obligatoirement à la soumission
        }
        CoreBankingGateway.AccountSnapshot account = coreBanking.findAccount(accountId)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Compte de " + roleLabel + " introuvable côté FinCore : " + accountId));
        if (!customerId.equals(account.customerId())) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le compte de " + roleLabel + " n'appartient pas au client.");
        }
        if (!"ACTIVE".equals(account.status())) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le compte de " + roleLabel + " n'est pas actif (statut " + account.status() + ").");
        }
        if (!product.getCurrency().equals(account.currency())) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Devise du compte (" + account.currency() + ") différente de la devise du produit ("
                            + product.getCurrency() + ").");
        }
    }

    static int kycRank(String level) {
        if (level == null) {
            return 0;
        }
        return switch (level.toUpperCase()) {
            case "LEVEL_3", "LVL3", "3" -> 3;
            case "LEVEL_2", "LVL2", "2" -> 2;
            case "LEVEL_1", "LVL1", "1" -> 1;
            default -> 0;
        };
    }

    private String nextReference() {
        LocalDate today = LocalDate.now(clock);
        String prefix = "LA-" + today.getYear() + "-";
        String candidate;
        do {
            candidate = prefix + String.format("%06d", (int) (Math.random() * 1_000_000));
        } while (applications.findByReference(candidate).isPresent());
        return candidate;
    }

    private String jsonRef(LoanApplication app) {
        return "{\"reference\":\"" + app.getReference() + "\",\"status\":\"" + app.getStatus() + "\"}";
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String sanitize(String filename) {
        if (filename == null || filename.isBlank()) {
            return "document";
        }
        return filename.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 indisponible", ex);
        }
    }
}
