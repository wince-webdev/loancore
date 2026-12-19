package com.wince.loancore.loan.application;

import com.wince.loancore.collection.domain.CollectionTask;
import com.wince.loancore.collection.infrastructure.CollectionTaskRepository;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.notification.application.NotificationService;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Passage en perte (RG-COL-06) : action d'un CREDIT_MANAGER, motif
 * obligatoire, écriture {@code WRITE_OFF} au sous-grand-livre, tâches de
 * recouvrement clôturées et client notifié via l'outbox.
 *
 * <p>Le capital restant est ramené à zéro par l'écriture (et non par un
 * paiement) : l'invariant RG-REP-05 devient
 * {@code outstanding = principal − Σ principal_paid − Σ written_off}.</p>
 */
@Service
public class LoanWriteOffService {

    private final LoanRepository loans;
    private final LoanLedgerEntryRepository ledger;
    private final CollectionTaskRepository tasks;
    private final NotificationService notifications;
    private final AuditWriter audit;
    private final Clock clock;
    private final TransactionTemplate tx;

    public LoanWriteOffService(LoanRepository loans, LoanLedgerEntryRepository ledger,
                               CollectionTaskRepository tasks, NotificationService notifications,
                               AuditWriter audit, Clock clock,
                               PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.ledger = ledger;
        this.tasks = tasks;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Loan writeOff(UUID actorId, UUID loanId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le motif du passage en perte est obligatoire (RG-COL-06).");
        }
        return tx.execute(status -> {
            Loan loan = loans.findByIdForUpdate(loanId)
                    .orElseThrow(() -> LoanService.notFound(loanId));
            if (loan.getStatus() != LoanStatus.ACTIVE && loan.getStatus() != LoanStatus.DEFAULTED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Passage en perte impossible depuis le statut " + loan.getStatus() + ".");
            }
            BigDecimal outstanding = loan.getOutstandingPrincipal();
            if (outstanding.signum() > 0) {
                LoanLedgerEntry entry = new LoanLedgerEntry();
                entry.setLoanId(loanId);
                entry.setEntryType(LoanLedgerEntry.EntryType.WRITE_OFF);
                entry.setDirection(LoanLedgerEntry.Direction.CREDIT);
                entry.setAmount(outstanding);
                entry.setBalancePrincipalAfter(BigDecimal.ZERO);
                entry.setExternalReference("WO-" + loanId);
                entry.setCreatedAt(clock.instant());
                ledger.save(entry);
            }
            loan.setOutstandingPrincipal(BigDecimal.ZERO);
            loan.setStatus(LoanStatus.WRITTEN_OFF);
            loans.save(loan);

            for (CollectionTask task : tasks.findByLoanIdOrderByCreatedAtAsc(loanId)) {
                if (task.getStatus() != CollectionTask.Status.DONE) {
                    task.setStatus(CollectionTask.Status.DONE);
                    task.setClosedAt(clock.instant());
                    tasks.save(task);
                }
            }
            notifications.loanWrittenOff(loan, reason);
            audit.write("LOAN_WRITTEN_OFF", actorId, "CREDIT_MANAGER", "Loan", loanId,
                    "{\"reason\":\"" + escape(reason) + "\",\"amount\":" + outstanding.toPlainString() + "}");
            return loan;
        });
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
