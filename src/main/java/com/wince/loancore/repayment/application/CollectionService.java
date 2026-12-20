package com.wince.loancore.repayment.application;

import com.wince.loancore.batch.application.JobRunService;
import com.wince.loancore.batch.domain.JobRun;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.repayment.domain.AttemptResult;
import com.wince.loancore.repayment.domain.CollectionAttempt;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.CollectionAttemptRepository;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Prélèvement automatique (RG-REP-03/04) : le jour d'échéance, et selon le
 * plan de relance <strong>J, J+1, J+3, J+7</strong>, on tente de débiter le
 * compte de remboursement. Chaque tentative a sa clé
 * {@code loan-{id}-inst-{n}-attempt-{k}} : FinCore ne peut pas débiter deux
 * fois, et le créneau unique {@code (échéance, date)} empêche deux tentatives
 * le même jour (RG-COL-07).
 *
 * <p>Un échec {@code INSUFFICIENT_FUNDS} laisse l'échéance impayée sans
 * pénalité avant le délai de grâce (les pénalités sont du ressort de
 * {@link com.wince.loancore.reporting.application.RiskService}).</p>
 */
@Service
public class CollectionService {

    private static final String JOB = "DAILY_COLLECTION";

    /** Jours de retard → numéro de tentative (J, J+1, J+3, J+7). */
    private static final Map<Integer, Integer> ATTEMPT_BY_OFFSET = Map.of(0, 1, 1, 2, 3, 3, 7, 4);

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final CollectionAttemptRepository attempts;
    private final PaymentRepository payments;
    private final RepaymentService repayment;
    private final AuditWriter audit;
    private final JobRunService jobRun;
    private final Clock clock;
    private final TransactionTemplate tx;

    public CollectionService(LoanRepository loans, RepaymentInstallmentRepository installments,
                             CollectionAttemptRepository attempts, PaymentRepository payments,
                             RepaymentService repayment, AuditWriter audit, JobRunService jobRun,
                             Clock clock, PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.installments = installments;
        this.attempts = attempts;
        this.payments = payments;
        this.repayment = repayment;
        this.audit = audit;
        this.jobRun = jobRun;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record CollectionRunResult(LocalDate businessDate, int attempted,
                                      int succeeded, boolean executed) {
    }

    /** Exécute (ou rejoue si FAILED) la collecte du jour métier donné. */
    public CollectionRunResult runDailyCollection(LocalDate businessDate) {
        Optional<JobRun> run = jobRun.begin(JOB, businessDate);
        if (run.isEmpty()) {
            return new CollectionRunResult(businessDate, 0, 0, false);
        }
        try {
            int[] counters = {0, 0};
            for (Loan loan : loans.findByStatusIn(
                    List.of(LoanStatus.ACTIVE, LoanStatus.DEFAULTED))) {
                // Un paiement PENDING (issue FinCore inconnue) bloque toute
                // nouvelle tentative : la reprise doit d'abord le trancher,
                // sinon on risquerait un second débit.
                if (payments.existsByLoanIdAndStatus(loan.getId(), PaymentStatus.PENDING)) {
                    continue;
                }
                List<RepaymentInstallment> schedule =
                        installments.findByLoanIdOrderByNumberAsc(loan.getId());
                for (RepaymentInstallment inst : schedule) {
                    if (inst.isFullyPaid()) {
                        continue;
                    }
                    long lateDays = ChronoUnit.DAYS.between(inst.getDueDate(), businessDate);
                    Integer attemptNumber = lateDays < 0
                            ? null : ATTEMPT_BY_OFFSET.get((int) lateDays);
                    if (attemptNumber == null
                            || attempts.existsByInstallmentIdAndAttemptDate(inst.getId(), businessDate)) {
                        continue;
                    }
                    attempt(loan, inst, attemptNumber, businessDate, counters);
                }
            }
            jobRun.succeed(run.get(), "{\"attempted\":" + counters[0]
                    + ",\"succeeded\":" + counters[1] + "}");
            return new CollectionRunResult(businessDate, counters[0], counters[1], true);
        } catch (RuntimeException ex) {
            jobRun.fail(run.get());
            throw ex;
        }
    }

    @Scheduled(cron = "0 0 6 * * *", zone = "Africa/Porto-Novo")
    public void scheduledDailyCollection() {
        // Jour métier = dernier jour ouvré (L9), idempotent par job_run.
        runDailyCollection(com.wince.loancore.shared.domain.BusinessCalendar
                .previousOrSameBusinessDay(LocalDate.now(clock)));
    }

    private void attempt(Loan loan, RepaymentInstallment inst, int attemptNumber,
                         LocalDate businessDate, int[] counters) {
        BigDecimal amount = inst.totalRemaining();
        if (amount.signum() <= 0) {
            return;
        }
        String key = "loan-" + loan.getId() + "-inst-" + inst.getNumber()
                + "-attempt-" + attemptNumber;
        AttemptResult result;
        UUID postingId = null;
        try {
            RepaymentResult paid = repayment.chargeAutomatic(loan.getId(), amount, key);
            result = AttemptResult.SUCCESS;
            postingId = paid.fincorePostingId();
            counters[1]++;
        } catch (LoanCoreException ex) {
            result = switch (ex.errorCode()) {
                case INSUFFICIENT_FUNDS -> AttemptResult.INSUFFICIENT_FUNDS;
                case CORE_BANKING_UNAVAILABLE -> AttemptResult.TECHNICAL_ERROR;
                default -> AttemptResult.ACCOUNT_BLOCKED;
            };
        }
        AttemptResult finalResult = result;
        UUID finalPostingId = postingId;
        tx.execute(status -> {
            CollectionAttempt record = new CollectionAttempt();
            record.setLoanId(loan.getId());
            record.setInstallmentId(inst.getId());
            record.setAttemptNumber(attemptNumber);
            record.setAttemptDate(businessDate);
            record.setIdempotencyKey(key);
            record.setResult(finalResult);
            record.setAmount(amount);
            record.setFincorePostingId(finalPostingId);
            attempts.save(record);
            audit.write("AUTO_DEBIT_ATTEMPT", null, "SYSTEM", "Installment", inst.getId(),
                    "{\"attempt\":" + attemptNumber + ",\"result\":\"" + finalResult
                            + "\",\"amount\":" + amount.toPlainString() + "}");
            return null;
        });
        counters[0]++;
    }

    /** Tentatives enregistrées pour un prêt (lecture API/audit). */
    public List<CollectionAttempt> attemptsOf(UUID loanId) {
        return attempts.findByLoanIdOrderByCreatedAtAsc(loanId);
    }
}
