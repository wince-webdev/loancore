package com.wince.loancore.scoring.service;

import com.wince.loancore.admin.infrastructure.SystemParamRepository;
import com.wince.loancore.application.application.LoanOriginationPort;
import com.wince.loancore.application.application.ScoringPort;
import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.domain.Decision;
import com.wince.loancore.application.domain.LoanApplication;
import com.wince.loancore.application.infrastructure.LoanApplicationRepository;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.integration.domain.CoreBankingGateway;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.scoring.application.ScorecardService;
import com.wince.loancore.scoring.domain.ScorecardDefinition;
import com.wince.loancore.scoring.domain.ScorecardVersion;
import com.wince.loancore.scoring.domain.ScoringContext;
import com.wince.loancore.scoring.domain.ScoringInputs;
import com.wince.loancore.scoring.domain.ScoringResult;
import com.wince.loancore.scoring.infrastructure.ScoringResultRepository;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.domain.SimulationTerms;
import com.wince.loancore.simulation.service.AmortizationCalculator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Service de scoring (F-L5, RG-SCO-01..09) : construit les entrées
 * (demande + simulation + comportement FinCore), applique knock-outs et
 * grille versionnée, persiste un résultat <strong>immuable</strong> et
 * fait avancer le workflow. FinCore injoignable ⇒ mode dégradé (RG-SCO-08).
 */
@Service
public class ScoringService implements ScoringPort {

    private static final Logger log = LoggerFactory.getLogger(ScoringService.class);
    private static final int BEHAVIOR_MONTHS = 6;

    private final LoanApplicationRepository applications;
    private final ProductRepository products;
    private final ScoringResultRepository results;
    private final ScorecardService scorecards;
    private final CoreBankingGateway coreBanking;
    private final LoanRepository loanRepository;
    private final LoanOriginationPort loanOrigination;
    private final SystemParamRepository systemParams;
    private final AuditWriter audit;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final ScoringEngine engine = new ScoringEngine();

    public ScoringService(LoanApplicationRepository applications,
                          ProductRepository products,
                          ScoringResultRepository results,
                          ScorecardService scorecards,
                          CoreBankingGateway coreBanking,
                          LoanRepository loanRepository,
                          LoanOriginationPort loanOrigination,
                          SystemParamRepository systemParams,
                          AuditWriter audit,
                          Clock clock,
                          ObjectMapper objectMapper,
                          PlatformTransactionManager transactionManager) {
        this.applications = applications;
        this.products = products;
        this.results = results;
        this.scorecards = scorecards;
        this.coreBanking = coreBanking;
        this.loanRepository = loanRepository;
        this.loanOrigination = loanOrigination;
        this.systemParams = systemParams;
        this.audit = audit;
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Résultat d'un scoring : ligne persistée + issue du moteur. */
    public record ScoringRun(ScoringResult result, ScoringEngine.Outcome outcome) {
    }

    /** Déclenchement automatique à la soumission (RG-APP-04). */
    @Override
    public void onSubmitted(UUID applicationId) {
        try {
            score(applicationId, true);
        } catch (RuntimeException ex) {
            // Ne jamais perdre une soumission pour un scoring en panne :
            // la demande reste SUBMITTED et un officier la prendra en charge.
            log.warn("Scoring automatique en échec pour {} : {} — dossier laissé en SUBMITTED",
                    applicationId, ex.getMessage());
        }
    }

    /** Rescore manuel (RG-SCO-07) : nouveau résultat, l'ancien est intact. */
    public ScoringRun rescore(UUID applicationId) {
        return score(applicationId, false);
    }

    private ScoringRun score(UUID applicationId, boolean firstScoring) {
        LoanApplication app = applications.findById(applicationId)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Demande introuvable : " + applicationId));
        Product product = products.findById(app.getProductId())
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Produit introuvable : " + app.getProductId()));
        if (firstScoring && app.getStatus() != ApplicationStatus.SUBMITTED) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Scoring initial possible uniquement depuis SUBMITTED (actuel : " + app.getStatus() + ").");
        }
        if (!firstScoring && (app.getStatus() == ApplicationStatus.DRAFT
                || app.getStatus() == ApplicationStatus.SUBMITTED
                || app.getStatus() == ApplicationStatus.NEEDS_INFO)) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Rescore impossible depuis le statut " + app.getStatus() + ".");
        }

        // ── Simulation de l'échéance du montant demandé ────────────────
        Currency currency = Currency.valueOf(product.getCurrency());
        LocalDate firstDue = LocalDate.now(clock).plusMonths(1);
        SimulationResponse simulation = simulate(product, currency, app.getRequestedAmount(),
                app.getRequestedTermMonths(), firstDue);
        BigDecimal installment = simulation.schedule()
                .get(Math.min(product.getGracePeriodMonths(), simulation.schedule().size() - 1))
                .totalDue();

        BigDecimal income = app.getMonthlyNetIncome();
        BigDecimal dti = debtToIncome(income, app.getOtherMonthlyObligations(), installment);
        BigDecimal maxEligible = maxEligibleAmount(product, currency, app, firstDue);

        // ── Comportement FinCore (hors transaction, RG-INT-04) ─────────
        CoreBankingGateway.BehaviorSummary behavior = null;
        boolean accountActive = true;
        try {
            var account = coreBanking.findAccount(app.getDisbursementAccountId());
            accountActive = account.map(a -> "ACTIVE".equals(a.status())).orElse(false);
            if (account.isPresent()) {
                behavior = coreBanking.behaviorSummary(app.getDisbursementAccountId(), BEHAVIOR_MONTHS);
            }
        } catch (LoanCoreException unavailable) {
            log.warn("FinCore injoignable pour le comportement du compte {} : mode dégradé",
                    app.getDisbursementAccountId());
            behavior = null;
        }

        ScoringInputs inputs = buildInputs(app, behavior, installment, dti);
        int age = ageYears(app.getBirthDateSnapshot());
        int ageAtMaturity = app.getBirthDateSnapshot() == null ? 0
                : Period.between(app.getBirthDateSnapshot(),
                        LocalDate.now(clock).plusMonths(app.getRequestedTermMonths())).getYears();
        boolean duplicate = applications.existsByCustomerIdAndProductIdAndStatusIn(
                app.getCustomerId(), app.getProductId(),
                java.util.Set.of(ApplicationStatus.SUBMITTED, ApplicationStatus.SCORED,
                        ApplicationStatus.UNDER_REVIEW, ApplicationStatus.NEEDS_INFO))
                && app.getStatus() != ApplicationStatus.SUBMITTED;
        // ── Données du portefeuille de prêts du CLIENT (L6) ─────────────
        // RG-SCO-01 : le défaut et les retards se jugent sur les prêts du
        // demandeur, jamais sur ceux des autres clients.
        List<Loan> customerLoans = loanRepository.findByCustomerId(app.getCustomerId());
        boolean hasActiveDefault = customerLoans.stream()
                .anyMatch(l -> l.getStatus() == LoanStatus.DEFAULTED);
        int maxDaysPastDue = customerLoans.stream()
                .mapToInt(Loan::getDaysPastDue)
                .max()
                .orElse(0);
        // Historique de remboursement : le prêt le plus récent du client,
        // sinon NONE (aucun historique propre à la demande).
        Loan clientLoan = customerLoans.stream()
                .max(java.util.Comparator.comparing(Loan::getCreatedAt))
                .orElse(null);
        ScoringInputs.RepaymentHistory repaymentHistory;
        if (clientLoan == null) {
            repaymentHistory = ScoringInputs.RepaymentHistory.NONE;
        } else if (clientLoan.getDaysPastDue() == 0) {
            repaymentHistory = ScoringInputs.RepaymentHistory.CLEAN;
        } else if (clientLoan.getDaysPastDue() <= 30) {
            repaymentHistory = ScoringInputs.RepaymentHistory.LATE_LE_30;
        } else {
            repaymentHistory = ScoringInputs.RepaymentHistory.LATE_GT_30;
        }
        // Remplacer l'historique dans les inputs (remplace le NONE hardcodé)
        inputs = new ScoringInputs(
                inputs.debtToIncomeAfter(),
                inputs.averageBalanceRatio(),
                inputs.incomeRegularity(),
                inputs.insufficientFundsRefusals(),
                inputs.incomeCoherenceRatio(),
                inputs.employmentType(),
                inputs.seniorityMonths(),
                repaymentHistory,
                inputs.accountAgeMonths(),
                inputs.ageYears(),
                inputs.kycLevel(),
                inputs.behaviorAvailable());
        ScoringContext context = new ScoringContext(
                age, ageAtMaturity,
                app.getKycLevelSnapshot(), product.getMinKycLevel(),
                hasActiveDefault,
                maxDaysPastDue,
                dti,
                systemParams.decimalValue("dti_hard_cap").orElse(new BigDecimal("0.50")),
                accountActive,
                duplicate,
                systemParams.decimalValue("max_age_at_maturity_years")
                        .map(BigDecimal::intValue).orElse(65));

        ScorecardVersion scorecard = scorecards.active();
        ScorecardDefinition definition = ScorecardDefinition.parse(scorecard.getDefinition(), objectMapper);
        ScoringEngine.Outcome outcome = engine.evaluate(inputs, definition, context,
                app.getRequestedAmount(), product.getAutoApprovalMaxAmount(), maxEligible);

        return tx.execute(status -> persist(applicationId, firstScoring, scorecard, outcome,
                maxEligible, product));
    }

    private ScoringRun persist(UUID applicationId, boolean firstScoring, ScorecardVersion scorecard,
                               ScoringEngine.Outcome outcome, BigDecimal maxEligible,
                               Product product) {
        LoanApplication app = applications.findById(applicationId).orElseThrow();

        ScoringResult result = new ScoringResult();
        result.setApplicationId(applicationId);
        result.setScorecardVersionId(scorecard.getId());
        result.setScore(outcome.score());
        result.setGrade(outcome.grade());
        result.setRecommendation(outcome.recommendation());
        result.setMaxEligibleAmount(maxEligible);
        result.setDebtToIncomeAfter(outcome.debtToIncomeAfter());
        result.setFactors(factorsJson(outcome));
        result.setReasonCodes(toJson(outcome.reasonCodes()));
        result.setKnockouts(toJson(outcome.knockouts()));
        ScoringResult saved = results.save(result);

        if (firstScoring) {
            app.transitionTo(ApplicationStatus.SCORED);
            ApplicationStatus target = switch (outcome.recommendation()) {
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
                app.setDecisionReason("Auto-approbation scoring (grade " + outcome.grade() + ")");
            }
            if (target == ApplicationStatus.AUTO_REJECTED) {
                app.setDecisionReason("Rejet automatique scoring : " + outcome.reasonCodes());
            }
            LoanApplication approvedApp = applications.save(app);
            if (target == ApplicationStatus.APPROVED) {
                // RG-CTR-01 : comme pour une décision manuelle (ApplicationService.decide),
                // l'auto-approbation émet immédiatement le contrat et le prêt CONTRACT_ISSUED.
                loanOrigination.createFromApproval(approvedApp, product);
            }
        }
        audit.write("APPLICATION_SCORED", null, "SYSTEM", "LoanApplication", applicationId,
                "{\"score\":" + outcome.score() + ",\"grade\":\"" + outcome.grade()
                        + "\",\"recommendation\":\"" + outcome.recommendation() + "\",\"rescore\":"
                        + !firstScoring + "}");
        return new ScoringRun(saved, outcome);
    }

    // ── Entrées ────────────────────────────────────────────────────────

    private ScoringInputs buildInputs(LoanApplication app, CoreBankingGateway.BehaviorSummary behavior,
                                      BigDecimal installment, BigDecimal dti) {
        boolean available = behavior != null;
        BigDecimal avgBalanceRatio = null;
        BigDecimal coherence = null;
        if (available) {
            avgBalanceRatio = installment.signum() > 0
                    ? behavior.averageDailyBalance().divide(installment, 8, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
            BigDecimal declared = app.getMonthlyNetIncome();
            coherence = declared != null && declared.signum() > 0
                    ? behavior.totalCredits()
                            .divide(BigDecimal.valueOf(BEHAVIOR_MONTHS), 8, RoundingMode.HALF_UP)
                            .divide(declared, 8, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;
        }
        return new ScoringInputs(
                dti,
                avgBalanceRatio,
                available ? behavior.creditsRegularity() : null,
                available ? behavior.insufficientFundsRefusals() : 0,
                coherence,
                app.getEmploymentType(),
                app.getSeniorityMonths() != null ? app.getSeniorityMonths() : 0,
                ScoringInputs.RepaymentHistory.NONE, // aucun prêt LoanCore avant L5/L6
                available ? behavior.accountAgeMonths() : 0,
                ageYears(app.getBirthDateSnapshot()),
                app.getKycLevelSnapshot(),
                available);
    }

    private int ageYears(LocalDate birth) {
        return birth == null ? 0 : Period.between(birth, LocalDate.now(clock)).getYears();
    }

    /** RG-SCO-06 : (charges + nouvelle échéance) / revenu net mensuel. */
    static BigDecimal debtToIncome(BigDecimal income, BigDecimal otherObligations, BigDecimal installment) {
        if (income == null || income.signum() <= 0) {
            return BigDecimal.ONE; // 100 % : KO-DTI mécanique, pas de revenu déclaré exploitable
        }
        BigDecimal charges = (otherObligations == null ? BigDecimal.ZERO : otherObligations).add(installment);
        return charges.divide(income, 8, RoundingMode.HALF_UP);
    }

    /** RG-SCO-06 : plus grand montant (pas de 10 000 XOF) respectant le plafond DTI produit. */
    private BigDecimal maxEligibleAmount(Product product, Currency currency, LoanApplication app,
                                         LocalDate firstDue) {
        BigDecimal cap = systemParams.decimalValue("dti_product_cap").orElse(new BigDecimal("0.33"));
        BigDecimal step = currency.scale() == 0 ? new BigDecimal("10000") : new BigDecimal("100");
        BigDecimal ceiling = app.getRequestedAmount().min(product.getMaxAmount());
        long maxSteps = ceiling.divide(step, 0, RoundingMode.DOWN).longValueExact();
        long lo = 0, hi = maxSteps; // invariant : lo éligible, on cherche le plus grand éligible
        while (lo < hi) {
            long mid = (lo + hi + 1) / 2;
            BigDecimal candidate = step.multiply(BigDecimal.valueOf(mid));
            SimulationResponse sim = simulate(product, currency, candidate,
                    app.getRequestedTermMonths(), firstDue);
            BigDecimal inst = sim.schedule()
                    .get(Math.min(product.getGracePeriodMonths(), sim.schedule().size() - 1)).totalDue();
            BigDecimal dti = debtToIncome(app.getMonthlyNetIncome(), app.getOtherMonthlyObligations(), inst);
            if (dti.compareTo(cap) <= 0) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return step.multiply(BigDecimal.valueOf(lo));
    }

    private SimulationResponse simulate(Product product, Currency currency, BigDecimal amount,
                                        int termMonths, LocalDate firstDue) {
        BigDecimal fee = AmortizationCalculator.originationFee(amount,
                product.getOriginationFeePercent(), product.getOriginationFeeMin(),
                product.getOriginationFeeMax(), currency.scale());
        return AmortizationCalculator.compute(new SimulationTerms(
                amount, product.getAnnualNominalRate(), termMonths,
                product.getAmortizationType(), product.getGracePeriodMonths(), fee,
                product.getInsuranceAnnualPercent() != null ? product.getInsuranceAnnualPercent() : BigDecimal.ZERO,
                currency, firstDue));
    }

    private String factorsJson(ScoringEngine.Outcome outcome) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (var e : outcome.evaluations()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("input", e.inputValue());
            detail.put("band", e.band());
            detail.put("points", e.points());
            detail.put("maxPoints", e.maxPoints());
            detail.put("unavailable", e.unavailable());
            map.put(e.code().name(), detail);
        }
        return toJson(map);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR,
                    "Sérialisation du résultat de scoring impossible.");
        }
    }
}
