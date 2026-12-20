package com.wince.loancore.reporting.application;

import com.wince.loancore.admin.infrastructure.SystemParamRepository;
import com.wince.loancore.batch.application.JobRunService;
import com.wince.loancore.batch.domain.JobRun;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import com.wince.loancore.reporting.domain.InterestAccrual;
import com.wince.loancore.reporting.domain.RiskClass;
import com.wince.loancore.reporting.domain.RiskSnapshot;
import com.wince.loancore.reporting.infrastructure.InterestAccrualRepository;
import com.wince.loancore.reporting.infrastructure.RiskSnapshotRepository;
import com.wince.loancore.shared.infrastructure.ClockConfig;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Pilotage du risque et rapports de base (F-L10) :
 * {@code portfolio} (RG-RPT-01/02), {@code aging} (RG-RPT-03),
 * {@code provisioning} (RG-RPT-04), {@code cashflow-forecast} (RG-RPT-05)
 * et l'instantané quotidien {@code risk_snapshot} (RG-RPT-06).
 *
 * <p>Les agrégations portent sur l'<strong>encours</strong> (capital restant
 * des prêts ACTIVE/DEFAULTED) et se font en mémoire sur des collections lues
 * en une passe : pas de N+1, et les formules restent lisibles pour l'audit.</p>
 */
@Service
public class ReportingService {

    private static final String JOB = "DAILY_RISK_SNAPSHOT";

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final LoanLedgerEntryRepository ledger;
    private final PaymentRepository payments;
    private final ProductRepository products;
    private final SystemParamRepository systemParams;
    private final RiskSnapshotRepository snapshots;
    private final InterestAccrualRepository accruals;
    private final JobRunService jobRun;
    private final ObjectMapper json;
    private final Clock clock;

    public ReportingService(LoanRepository loans, RepaymentInstallmentRepository installments,
                            LoanLedgerEntryRepository ledger, PaymentRepository payments,
                            ProductRepository products, SystemParamRepository systemParams,
                            RiskSnapshotRepository snapshots, InterestAccrualRepository accruals,
                            JobRunService jobRun, ObjectMapper json, Clock clock) {
        this.loans = loans;
        this.installments = installments;
        this.ledger = ledger;
        this.payments = payments;
        this.products = products;
        this.systemParams = systemParams;
        this.snapshots = snapshots;
        this.accruals = accruals;
        this.jobRun = jobRun;
        this.json = json;
        this.clock = clock;
    }

    // ── DTO ───────────────────────────────────────────────────────────

    public record PortfolioReport(
            BigDecimal totalOutstanding,
            long activeLoans,
            long defaultedLoans,
            BigDecimal par30,
            BigDecimal par90,
            BigDecimal monthDisbursements,
            BigDecimal monthRepayments,
            BigDecimal monthInterestCollected,
            BigDecimal monthPenaltyCollected,
            Map<String, BigDecimal> outstandingByProduct,
            Map<String, BigDecimal> outstandingByRiskClass,
            long restructuredLoans,
            BigDecimal accruedInterestReceivable) {
    }

    public record AgingBucket(String bucket, BigDecimal outstanding) {
    }

    public record ProvisioningLine(String riskClass, BigDecimal outstanding,
                                   BigDecimal rate, BigDecimal provision) {
    }

    public record ProvisioningReport(List<ProvisioningLine> lines, BigDecimal totalProvisions) {
    }

    public record CashflowMonth(String month, BigDecimal principal,
                                BigDecimal interest, BigDecimal total) {
    }

    // ── Rapports ─────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public PortfolioReport portfolio() {
        List<Loan> all = loans.findAll();
        List<Loan> outstandingLoans = inBook(all);
        BigDecimal total = sum(outstandingLoans, Loan::getOutstandingPrincipal);
        BigDecimal par30Base = sum(outstandingLoans.stream()
                .filter(l -> l.getDaysPastDue() > 30).toList(), Loan::getOutstandingPrincipal);
        BigDecimal par90Base = sum(outstandingLoans.stream()
                .filter(l -> l.getDaysPastDue() > 90).toList(), Loan::getOutstandingPrincipal);

        LocalDate firstOfMonth = LocalDate.now(clock).withDayOfMonth(1);
        Instant from = firstOfMonth.atStartOfDay(ClockConfig.BANKING_ZONE).toInstant();
        Instant to = firstOfMonth.plusMonths(1).atStartOfDay(ClockConfig.BANKING_ZONE).toInstant();
        Map<Long, String> productCodes = products.findAll().stream()
                .collect(Collectors.toMap(Product::getId, Product::getCode));

        return new PortfolioReport(total,
                all.stream().filter(l -> l.getStatus() == LoanStatus.ACTIVE).count(),
                all.stream().filter(l -> l.getStatus() == LoanStatus.DEFAULTED).count(),
                ratio(par30Base, total), ratio(par90Base, total),
                sum(ledger.findByCreatedAtBetween(from, to).stream()
                        .filter(e -> e.getEntryType() == LoanLedgerEntry.EntryType.DISBURSEMENT)
                        .toList(), LoanLedgerEntry::getAmount),
                payments.findByStatusAndCompletedAtBetween(PaymentStatus.COMPLETED,
                                from, to).stream().map(com.wince.loancore.repayment.domain.Payment::getAmount)
                        .reduce(BigDecimal.ZERO, BigDecimal::add),
                sum(ledger.findByCreatedAtBetween(from, to).stream()
                        .filter(e -> e.getEntryType() == LoanLedgerEntry.EntryType.INTEREST_PAYMENT)
                        .toList(), LoanLedgerEntry::getAmount),
                sum(ledger.findByCreatedAtBetween(from, to).stream()
                        .filter(e -> e.getEntryType() == LoanLedgerEntry.EntryType.PENALTY_PAYMENT)
                        .toList(), LoanLedgerEntry::getAmount),
                groupSum(outstandingLoans, l -> productCodes.getOrDefault(l.getProductId(), "UNKNOWN"),
                        Loan::getOutstandingPrincipal),
                groupSum(outstandingLoans, Loan::getRiskClass, Loan::getOutstandingPrincipal),
                outstandingLoans.stream().filter(Loan::isRestructured).count(),
                accruedInterestReceivable());
    }

    @Transactional(readOnly = true)
    public List<AgingBucket> aging() {
        Map<String, BigDecimal> buckets = new LinkedHashMap<>();
        buckets.put("0", BigDecimal.ZERO);
        buckets.put("1-30", BigDecimal.ZERO);
        buckets.put("31-60", BigDecimal.ZERO);
        buckets.put("61-90", BigDecimal.ZERO);
        buckets.put(">90", BigDecimal.ZERO);
        for (Loan loan : inBook(loans.findAll())) {
            int dpd = loan.getDaysPastDue();
            String bucket = dpd == 0 ? "0" : dpd <= 30 ? "1-30" : dpd <= 60 ? "31-60"
                    : dpd <= 90 ? "61-90" : ">90";
            buckets.merge(bucket, loan.getOutstandingPrincipal(), BigDecimal::add);
        }
        return buckets.entrySet().stream()
                .map(e -> new AgingBucket(e.getKey(), e.getValue())).toList();
    }

    @Transactional(readOnly = true)
    public ProvisioningReport provisioning() {
        Map<String, BigDecimal> byClass = groupSum(inBook(loans.findAll()),
                Loan::getRiskClass, Loan::getOutstandingPrincipal);
        List<ProvisioningLine> lines = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (RiskClass riskClass : RiskClass.values()) {
            BigDecimal outstanding = byClass.getOrDefault(riskClass.name(), BigDecimal.ZERO);
            BigDecimal rate = systemParams.decimalValue(riskClass.provisionParamKey())
                    .orElseGet(() -> new BigDecimal(riskClass.defaultProvisionRate()));
            BigDecimal provision = outstanding.multiply(rate).setScale(2, RoundingMode.HALF_UP);
            lines.add(new ProvisioningLine(riskClass.name(), outstanding, rate, provision));
            total = total.add(provision);
        }
        return new ProvisioningReport(List.copyOf(lines), total);
    }

    @Transactional(readOnly = true)
    public List<CashflowMonth> cashflowForecast(int months) {
        if (months < 1 || months > 60) {
            throw new com.wince.loancore.shared.domain.LoanCoreException(
                    com.wince.loancore.shared.domain.ErrorCode.VALIDATION_FAILED,
                    "Le nombre de mois doit être entre 1 et 60.");
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate horizon = today.plusMonths(months);
        Map<YearMonth, BigDecimal[]> byMonth = new TreeMap<>();
        for (int i = 0; i < months; i++) {
            byMonth.put(YearMonth.from(today.plusMonths(i)),
                    new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
        }
        for (Loan loan : inBook(loans.findAll())) {
            for (RepaymentInstallment inst : installments.findByLoanIdOrderByNumberAsc(loan.getId())) {
                if (inst.isFullyPaid() || inst.getDueDate().isBefore(today)
                        || !inst.getDueDate().isBefore(horizon)) {
                    continue;
                }
                BigDecimal[] bucket = byMonth.get(YearMonth.from(inst.getDueDate()));
                if (bucket == null) {
                    continue;
                }
                bucket[0] = bucket[0].add(inst.remainingPrincipal());
                bucket[1] = bucket[1].add(inst.remainingInterest());
            }
        }
        return byMonth.entrySet().stream()
                .map(e -> new CashflowMonth(e.getKey().toString(), e.getValue()[0],
                        e.getValue()[1], e.getValue()[0].add(e.getValue()[1])))
                .toList();
    }

    // ── Instantané quotidien (RG-RPT-06) ─────────────────────────────

    public record SnapshotRunResult(LocalDate businessDate, boolean executed) {
    }

    /** Instantané du jour métier (rejouable : un seul par date). */
    public SnapshotRunResult runDailySnapshot(LocalDate businessDate) {
        Optional<JobRun> run = jobRun.begin(JOB, businessDate);
        if (run.isEmpty()) {
            return new SnapshotRunResult(businessDate, false);
        }
        try {
            takeSnapshot(businessDate);
            jobRun.succeed(run.get(), "{}");
            return new SnapshotRunResult(businessDate, true);
        } catch (RuntimeException ex) {
            jobRun.fail(run.get());
            throw ex;
        }
    }

    @Scheduled(cron = "30 0 6 * * *", zone = "Africa/Porto-Novo")
    public void scheduledDailySnapshot() {
        runDailySnapshot(com.wince.loancore.shared.domain.BusinessCalendar
                .previousOrSameBusinessDay(LocalDate.now(clock)));
    }

    /** Un seul instantané par date (UNIQUE) ; rejouer rend l'existant. */
    @Transactional
    public RiskSnapshot takeSnapshot(LocalDate date) {
        Optional<RiskSnapshot> existing = snapshots.findBySnapshotDate(date);
        if (existing.isPresent()) {
            return existing.get();
        }
        PortfolioReport report = portfolio();
        ProvisioningReport provisioning = provisioning();
        RiskSnapshot snapshot = new RiskSnapshot();
        snapshot.setSnapshotDate(date);
        snapshot.setTotalOutstanding(report.totalOutstanding());
        snapshot.setActiveLoans((int) report.activeLoans());
        snapshot.setDefaultedLoans((int) report.defaultedLoans());
        snapshot.setPar30(report.par30());
        snapshot.setPar90(report.par90());
        snapshot.setProvisions(provisioning.totalProvisions());
        snapshot.setByClass(json.writeValueAsString(report.outstandingByRiskClass()));
        return snapshots.save(snapshot);
    }

    @Transactional(readOnly = true)
    public List<RiskSnapshot> snapshots() {
        return snapshots.findAllByOrderBySnapshotDateAsc();
    }

    /**
     * Créances d'intérêts : total couru (L9) moins total encaissé, jamais
     * négatif. Indicateur de pilotage, pas une écriture comptable FinCore.
     */
    private BigDecimal accruedInterestReceivable() {
        BigDecimal accrued = accruals.findAll().stream().map(InterestAccrual::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal collected = ledger.findAll().stream()
                .filter(e -> e.getEntryType() == LoanLedgerEntry.EntryType.INTEREST_PAYMENT)
                .map(LoanLedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal receivable = accrued.subtract(collected);
        return receivable.signum() > 0 ? receivable : BigDecimal.ZERO;
    }

    // ── Outils ───────────────────────────────────────────────────────

    /** Encours = prêts ACTIVE ou DEFAULTED (les CLOSED/WRITTEN_OFF sortent du bilan). */
    private static List<Loan> inBook(List<Loan> all) {
        return all.stream()
                .filter(l -> l.getStatus() == LoanStatus.ACTIVE || l.getStatus() == LoanStatus.DEFAULTED)
                .toList();
    }

    private static <T> BigDecimal sum(List<T> items, Function<T, BigDecimal> getter) {
        return items.stream().map(getter).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static Map<String, BigDecimal> groupSum(List<Loan> lo,
                                                    Function<Loan, String> classifier,
                                                    Function<Loan, BigDecimal> amount) {
        Map<String, BigDecimal> result = new TreeMap<>();
        for (Loan loan : lo) {
            result.merge(classifier.apply(loan), amount.apply(loan), BigDecimal::add);
        }
        return result;
    }

    /** PAR = encours en risque / encours total, 6 décimales ; 0 si portefeuille vide. */
    private static BigDecimal ratio(BigDecimal numerator, BigDecimal denominator) {
        return denominator.signum() == 0 ? BigDecimal.ZERO
                : numerator.divide(denominator, 6, RoundingMode.HALF_UP);
    }

}
