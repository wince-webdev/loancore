package com.wince.loancore.collection.application;

import com.wince.loancore.admin.infrastructure.SystemParamRepository;
import com.wince.loancore.batch.application.JobRunService;
import com.wince.loancore.batch.domain.JobRun;
import com.wince.loancore.collection.domain.CollectionTask;
import com.wince.loancore.collection.infrastructure.CollectionTaskRepository;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.notification.application.NotificationService;
import com.wince.loancore.repayment.domain.AttemptResult;
import com.wince.loancore.repayment.infrastructure.CollectionAttemptRepository;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Recouvrement avancé (F-L8, phase L7) :
 * <ul>
 *   <li><strong>relances</strong> J-3 / J0 (échec) / J+1 / J+7 / J+30 via
 *       l'outbox transactionnelle, gabarits en français (RG-COL-04) ;</li>
 *   <li><strong>tâche de recouvrement</strong> créée dès J+1 et assignée
 *       équitablement entre les COLLECTOR (RG-COL-05) ;</li>
 *   <li><strong>promesse de paiement</strong> : une promesse non tenue
 *       rouvre automatiquement la tâche ; une régularisation la clôt.</li>
 * </ul>
 * Le traitement quotidien est rejouable ({@code job_run}) et chaque relance
 * est dédupliquée dans l'outbox (index partiel unique).
 */
@Service
public class CollectionTaskService {

    private static final String JOB = "DAILY_COLLECTION_TASKS";
    private static final String COLLECTOR_POOL = "collector_pool";

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final CollectionTaskRepository tasks;
    private final CollectionAttemptRepository attempts;
    private final SystemParamRepository systemParams;
    private final NotificationService notifications;
    private final AuditWriter audit;
    private final JobRunService jobRun;
    private final Clock clock;
    private final TransactionTemplate tx;

    public CollectionTaskService(LoanRepository loans, RepaymentInstallmentRepository installments,
                                 CollectionTaskRepository tasks, CollectionAttemptRepository attempts,
                                 SystemParamRepository systemParams, NotificationService notifications,
                                 AuditWriter audit, JobRunService jobRun, Clock clock,
                                 PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.installments = installments;
        this.tasks = tasks;
        this.attempts = attempts;
        this.systemParams = systemParams;
        this.notifications = notifications;
        this.audit = audit;
        this.jobRun = jobRun;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record TaskRunResult(LocalDate businessDate, int tasksCreated, int tasksReopened,
                                int tasksClosed, int remindersQueued, boolean executed) {
    }

    /** Exécute (ou rejoue si FAILED) le traitement du jour métier donné. */
    public TaskRunResult runDailyTasks(LocalDate businessDate) {
        Optional<JobRun> run = jobRun.begin(JOB, businessDate);
        if (run.isEmpty()) {
            return new TaskRunResult(businessDate, 0, 0, 0, 0, false);
        }
        try {
            TaskRunResult result = tx.execute(status -> process(businessDate));
            jobRun.succeed(run.get(), "{\"created\":" + result.tasksCreated()
                    + ",\"reopened\":" + result.tasksReopened()
                    + ",\"closed\":" + result.tasksClosed()
                    + ",\"reminders\":" + result.remindersQueued() + "}");
            return result;
        } catch (RuntimeException ex) {
            jobRun.fail(run.get());
            throw ex;
        }
    }

    @Scheduled(cron = "0 20 6 * * *", zone = "Africa/Porto-Novo")
    public void scheduledDailyTasks() {
        runDailyTasks(com.wince.loancore.shared.domain.BusinessCalendar
                .previousOrSameBusinessDay(LocalDate.now(clock)));
    }

    private TaskRunResult process(LocalDate date) {
        int created = 0;
        int reopened = 0;
        int closed = 0;
        int reminders = 0;
        List<UUID> pool = collectorPool();

        // 1) Tâches de prêts sortis du bilan (soldés ou passés en perte).
        for (CollectionTask task : tasks.findByStatusNotOrderByCreatedAtAsc(CollectionTask.Status.DONE)) {
            Loan loan = loans.findById(task.getLoanId()).orElse(null);
            if (loan == null || loan.getStatus() == LoanStatus.CLOSED
                    || loan.getStatus() == LoanStatus.WRITTEN_OFF) {
                closeTask(task, "Prêt clos ou passé en perte", date);
                closed++;
            }
        }

        // 2) Par prêt en encours : promesse non tenue, ouverture, régularisation.
        for (Loan loan : loans.findByStatusIn(List.of(LoanStatus.ACTIVE, LoanStatus.DEFAULTED))) {
            List<RepaymentInstallment> schedule =
                    installments.findByLoanIdOrderByNumberAsc(loan.getId());
            int dpd = RepaymentInstallment.daysPastDue(schedule, date);
            Optional<CollectionTask> open = tasks.findFirstByLoanIdAndStatusNotOrderByCreatedAtAsc(
                    loan.getId(), CollectionTask.Status.DONE);

            if (open.isPresent() && open.get().getStatus() == CollectionTask.Status.PROMISE_TO_PAY
                    && open.get().getPromiseDate() != null
                    && open.get().getPromiseDate().isBefore(date) && dpd >= 1) {
                CollectionTask task = open.get();
                task.setStatus(CollectionTask.Status.OPEN);
                task.setNotes(appendNote(task.getNotes(),
                        "Promesse du " + task.getPromiseDate() + " non tenue (constat " + date + ")"));
                tasks.save(task);
                notifications.promiseBroken(task);
                audit.write("COLLECTION_PROMISE_BROKEN", null, "SYSTEM", "CollectionTask",
                        task.getId(), "{\"promiseDate\":\"" + task.getPromiseDate() + "\"}");
                reopened++;
            }

            if (dpd == 0) {
                if (open.isPresent()) {
                    closeTask(open.get(), "Régularisation complète", date);
                    closed++;
                }
            } else if (open.isEmpty()) {
                RepaymentInstallment oldest = schedule.stream()
                        .filter(i -> i.scheduledRemaining().signum() > 0)
                        .findFirst().orElse(null);
                CollectionTask task = new CollectionTask();
                task.setLoanId(loan.getId());
                task.setInstallmentId(oldest == null ? null : oldest.getId());
                task.setAssignedTo(pickCollector(pool));
                task.setPriority(priorityFor(dpd));
                task.setStatus(CollectionTask.Status.OPEN);
                task.setNotes("Ouverture automatique à J+1 (DPD " + dpd + ")");
                tasks.save(task);
                audit.write("COLLECTION_TASK_CREATED", null, "SYSTEM", "CollectionTask",
                        task.getId(), "{\"loanId\":\"" + loan.getId() + "\",\"dpd\":" + dpd
                                + ",\"assignedTo\":" + (task.getAssignedTo() == null
                                        ? "null" : "\"" + task.getAssignedTo() + "\"") + "}");
                created++;
            }

            // 3) Calendrier de relances (RG-COL-04).
            for (RepaymentInstallment inst : schedule) {
                if (inst.isFullyPaid()) {
                    continue;
                }
                long offset = ChronoUnit.DAYS.between(inst.getDueDate(), date);
                boolean queued = switch ((int) offset) {
                    case -3 -> notifications.reminderBeforeDue(loan, inst);
                    case 0 -> debitFailedToday(inst, date) && notifications.debitFailed(loan, inst);
                    case 1 -> notifications.overdueJ1(loan, inst);
                    case 7 -> notifications.softNoticeJ7(loan, inst);
                    case 30 -> notifications.defaultNoticeJ30(loan, inst);
                    default -> false;
                };
                if (queued) {
                    reminders++;
                }
            }
        }
        return new TaskRunResult(date, created, reopened, closed, reminders, true);
    }

    /** J0 : une tentative de prélèvement a échoué aujourd'hui. */
    private boolean debitFailedToday(RepaymentInstallment inst, LocalDate date) {
        return attempts.findByInstallmentIdAndAttemptDate(inst.getId(), date).stream()
                .anyMatch(a -> a.getResult() != AttemptResult.SUCCESS);
    }

    private void closeTask(CollectionTask task, String reason, LocalDate date) {
        task.setStatus(CollectionTask.Status.DONE);
        task.setClosedAt(clock.instant());
        task.setNotes(appendNote(task.getNotes(), reason + " (" + date + ")"));
        tasks.save(task);
        audit.write("COLLECTION_TASK_CLOSED", null, "SYSTEM", "CollectionTask",
                task.getId(), "{\"reason\":\"" + reason + "\"}");
    }

    private static int priorityFor(int dpd) {
        if (dpd > 90) {
            return 1;
        }
        if (dpd > 30) {
            return 3;
        }
        return dpd > 7 ? 5 : 7;
    }

    private List<UUID> collectorPool() {
        List<UUID> pool = new ArrayList<>();
        systemParams.findById(COLLECTOR_POOL).ifPresent(param ->
                Arrays.stream(param.getValue().split(","))
                        .map(String::trim)
                        .filter(value -> !value.isEmpty())
                        .forEach(value -> pool.add(UUID.fromString(value))));
        return pool;
    }

    /** Répartition équitable : le COLLECTOR qui a le moins de tâches ouvertes. */
    private UUID pickCollector(List<UUID> pool) {
        UUID best = null;
        long bestLoad = Long.MAX_VALUE;
        for (UUID collector : pool) {
            long load = tasks.countByAssignedToAndStatusNot(collector, CollectionTask.Status.DONE);
            if (load < bestLoad || (load == bestLoad && best != null
                    && collector.toString().compareTo(best.toString()) < 0)) {
                best = collector;
                bestLoad = load;
            }
        }
        return best;
    }

    private static String appendNote(String notes, String addition) {
        return notes == null || notes.isBlank() ? addition : notes + " | " + addition;
    }

    // ── API : lecture et mise à jour ──────────────────────────────────

    @Transactional(readOnly = true)
    public List<CollectionTask> list(UUID actorId, String role) {
        return "COLLECTOR".equals(role)
                ? tasks.findByAssignedToOrderByCreatedAtAsc(actorId)
                : tasks.findAll(org.springframework.data.domain.Sort.by("createdAt"));
    }

    /** Champs modifiables d'une tâche (PATCH partiel : null = inchangé). */
    public record TaskUpdate(CollectionTask.Status status, LocalDate promiseDate,
                             BigDecimal promiseAmount, String notes, UUID assignedTo) {
    }

    @Transactional
    public CollectionTask update(UUID actorId, String role, UUID taskId, TaskUpdate update) {
        CollectionTask task = tasks.findById(taskId)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Tâche de recouvrement introuvable : " + taskId));
        if ("COLLECTOR".equals(role) && !actorId.equals(task.getAssignedTo())) {
            throw new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                    "Tâche de recouvrement introuvable : " + taskId); // 404, jamais 403
        }
        if (update.assignedTo() != null) {
            if (!"CREDIT_MANAGER".equals(role)) {
                throw new LoanCoreException(ErrorCode.ACCESS_DENIED,
                        "Seul un CREDIT_MANAGER peut réassigner une tâche.");
            }
            task.setAssignedTo(update.assignedTo());
        }
        if (update.notes() != null) {
            task.setNotes(update.notes());
        }
        if (update.promiseAmount() != null) {
            task.setPromiseAmount(update.promiseAmount());
        }
        if (update.promiseDate() != null) {
            task.setPromiseDate(update.promiseDate());
        }
        if (update.status() != null) {
            if (update.status() == CollectionTask.Status.PROMISE_TO_PAY) {
                LocalDate promise = task.getPromiseDate();
                if (promise == null) {
                    throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                            "Une promesse de paiement exige une date.");
                }
                if (promise.isBefore(LocalDate.now(clock))) {
                    throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                            "La date de promesse ne peut pas être passée.");
                }
            }
            task.setStatus(update.status());
            if (update.status() == CollectionTask.Status.DONE) {
                task.setClosedAt(clock.instant());
            }
        }
        tasks.save(task);
        audit.write("COLLECTION_TASK_UPDATED", actorId, role, "CollectionTask", taskId,
                "{\"status\":\"" + task.getStatus() + "\"}");
        return task;
    }
}
