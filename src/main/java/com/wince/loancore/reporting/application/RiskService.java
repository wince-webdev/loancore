package com.wince.loancore.reporting.application;

import com.wince.loancore.batch.application.JobRunService;
import com.wince.loancore.batch.domain.JobRun;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.reporting.domain.InterestAccrual;
import com.wince.loancore.reporting.domain.RiskClass;
import com.wince.loancore.reporting.infrastructure.InterestAccrualRepository;
import com.wince.loancore.shared.domain.Currency;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Traitement quotidien du risque (RG-COL-01/02/03/06) : DPD par prêt,
 * classification, pénalités de retard plafonnées.
 *
 * <p>Rejouable (RG-COL-07) : la journée est réservée dans {@code job_run} et
 * chaque accumulation de pénalité porte une référence externe unique
 * {@code PEN-{échéance}-{date}} : relancer la journée ne double jamais rien.</p>
 */
@Service
public class RiskService {

    private static final String JOB = "DAILY_RISK";

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final LoanLedgerEntryRepository ledger;
    private final ProductRepository products;
    private final InterestAccrualRepository accruals;
    private final AuditWriter audit;
    private final JobRunService jobRun;
    private final Clock clock;
    private final TransactionTemplate tx;

    public RiskService(LoanRepository loans, RepaymentInstallmentRepository installments,
                       LoanLedgerEntryRepository ledger, ProductRepository products,
                       InterestAccrualRepository accruals, AuditWriter audit,
                       JobRunService jobRun, Clock clock,
                       PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.installments = installments;
        this.ledger = ledger;
        this.products = products;
        this.accruals = accruals;
        this.audit = audit;
        this.jobRun = jobRun;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Résultat d'une exécution (pour les tests et l'API admin). */
    public record RiskRunResult(LocalDate businessDate, int loansProcessed,
                                int penaltiesAccrued, int interestAccrued, boolean executed) {
    }

    /** Exécute (ou rejoue si FAILED) le traitement du jour métier donné. */
    public RiskRunResult runDailyRisk(LocalDate businessDate) {
        Optional<JobRun> run = jobRun.begin(JOB, businessDate);
        if (run.isEmpty()) {
            return new RiskRunResult(businessDate, 0, 0, 0, false);
        }
        try {
            RiskRunResult result = tx.execute(status -> process(businessDate));
            jobRun.succeed(run.get(), "{\"loans\":" + result.loansProcessed()
                    + ",\"penalties\":" + result.penaltiesAccrued()
                    + ",\"interestAccrued\":" + result.interestAccrued() + "}");
            return result;
        } catch (RuntimeException ex) {
            jobRun.fail(run.get());
            throw ex;
        }
    }

    @Scheduled(cron = "0 0 6 * * *", zone = "Africa/Porto-Novo")
    public void scheduledDailyRisk() {
        // Jour métier = dernier jour ouvré (week-ends et fêtes du Bénin, L9).
        runDailyRisk(com.wince.loancore.shared.domain.BusinessCalendar
                .previousOrSameBusinessDay(LocalDate.now(clock)));
    }

    private RiskRunResult process(LocalDate businessDate) {
        int processed = 0;
        int penalties = 0;
        int interestAccrued = 0;
        for (Loan loan : loans.findByStatusIn(List.of(LoanStatus.ACTIVE, LoanStatus.DEFAULTED))) {
            List<RepaymentInstallment> schedule =
                    installments.findByLoanIdOrderByNumberAsc(loan.getId());
            if (schedule.isEmpty()) {
                continue;
            }
            int dpd = RepaymentInstallment.daysPastDue(schedule, businessDate);
            RiskClass riskClass = RiskClass.forDpd(dpd);
            boolean changed = loan.getDaysPastDue() != dpd
                    || !riskClass.name().equals(loan.getRiskClass());
            loan.setDaysPastDue(dpd);
            loan.setRiskClass(riskClass.name());
            if (dpd > 90 && loan.getStatus() == LoanStatus.ACTIVE) {
                loan.setStatus(LoanStatus.DEFAULTED); // RG-COL-06
            } else if (dpd == 0 && loan.getStatus() == LoanStatus.DEFAULTED) {
                loan.setStatus(LoanStatus.ACTIVE);     // régularisation complète
            }
            for (RepaymentInstallment inst : schedule) {
                if (!inst.isFullyPaid() && inst.getDueDate().isBefore(businessDate)) {
                    inst.setStatus(RepaymentInstallment.Status.OVERDUE);
                }
            }
            Product product = products.findById(loan.getProductId()).orElse(null);
            if (product != null) {
                for (RepaymentInstallment inst : schedule) {
                    penalties += accruePenalty(loan, inst, product, businessDate);
                }
            }
            interestAccrued += accrueInterest(loan, businessDate);
            loans.save(loan);
            if (changed) {
                audit.write("RISK_CLASSIFIED", null, "SYSTEM", "Loan", loan.getId(),
                        "{\"dpd\":" + dpd + ",\"riskClass\":\"" + riskClass.name() + "\"}");
            }
            processed++;
        }
        return new RiskRunResult(businessDate, processed, penalties, interestAccrued, true);
    }

    /**
     * Couru du jour : {@code encours × taux annuel / 360}, une ligne unique par
     * (prêt, date). Indicateur de pilotage, non comptabilisé dans FinCore.
     */
    private int accrueInterest(Loan loan, LocalDate date) {
        if (loan.getOutstandingPrincipal().signum() <= 0
                || accruals.existsByLoanIdAndAccrualDate(loan.getId(), date)) {
            return 0;
        }
        Currency currency = Currency.valueOf(loan.getCurrency());
        BigDecimal daily = loan.getOutstandingPrincipal()
                .multiply(loan.getAnnualNominalRate())
                .divide(BigDecimal.valueOf(360), currency.scale(), RoundingMode.HALF_UP);
        if (daily.signum() <= 0) {
            return 0;
        }
        InterestAccrual accrual = new InterestAccrual();
        accrual.setLoanId(loan.getId());
        accrual.setAccrualDate(date);
        accrual.setAmount(daily);
        accruals.save(accrual);
        return 1;
    }

    /**
     * RG-COL-02 : pénalité = échu impayé × taux journalier, après le délai de
     * grâce, plafonnée à {@code late_penalty_cap_percent} de l'échu.
     * Une seule accumulation par (échéance, date).
     */
    private int accruePenalty(Loan loan, RepaymentInstallment inst, Product product,
                              LocalDate date) {
        BigDecimal base = inst.scheduledRemaining();
        if (base.signum() == 0 || product.getLatePenaltyDailyPercent() == null) {
            return 0;
        }
        long chargeableDays = ChronoUnit.DAYS.between(inst.getDueDate(), date)
                - product.getPenaltyGraceDays();
        if (chargeableDays <= 0) {
            return 0;
        }
        Currency currency = Currency.valueOf(loan.getCurrency());
        BigDecimal capPercent = product.getLatePenaltyCapPercent() == null
                ? BigDecimal.ONE : product.getLatePenaltyCapPercent();
        BigDecimal cap = base.multiply(capPercent).setScale(currency.scale(), RoundingMode.DOWN);
        BigDecimal accrued = inst.getPenaltyDue();
        if (accrued.compareTo(cap) >= 0) {
            return 0;
        }
        // Cible = formule complète (échu × taux × jours), plafonnée. Le delta
        // rattrape les jours non traités : un job manqué se répare au suivant,
        // et un rejeu ne crée rien (cible déjà atteinte).
        BigDecimal target = base.multiply(product.getLatePenaltyDailyPercent())
                .multiply(BigDecimal.valueOf(chargeableDays))
                .setScale(currency.scale(), RoundingMode.DOWN)
                .min(cap);
        BigDecimal delta = target.subtract(accrued);
        if (delta.signum() <= 0) {
            return 0;
        }
        String reference = "PEN-" + inst.getId() + "-" + date;
        if (ledger.existsByExternalReference(reference)) {
            return 0; // journée déjà comptabilisée (rejeu)
        }
        inst.setPenaltyDue(accrued.add(delta));

        LoanLedgerEntry entry = new LoanLedgerEntry();
        entry.setLoanId(loan.getId());
        entry.setInstallmentId(inst.getId());
        entry.setEntryType(LoanLedgerEntry.EntryType.PENALTY_ACCRUAL);
        entry.setDirection(LoanLedgerEntry.Direction.DEBIT);
        entry.setAmount(delta);
        entry.setBalancePrincipalAfter(loan.getOutstandingPrincipal());
        entry.setExternalReference(reference);
        entry.setCreatedAt(clock.instant());
        ledger.save(entry);
        return 1;
    }
}
