package com.wince.loancore.notification.application;

import com.wince.loancore.collection.domain.CollectionTask;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.notification.infrastructure.OutboxEventRepository;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Fabrique de notifications en français (RG-NTF-01) écrites dans l'outbox
 * transactionnelle. Chaque envoi est dédupliqué par
 * {@code (aggregate_id, event_type)} : rejouer un batch ne renvoie pas deux
 * fois le même message (RG-COL-04/07).
 *
 * <p>La transaction de l'action métier est obligatoire : la notification est
 * committée avec elle, jamais avant ni après.</p>
 */
@Service
public class NotificationService {

    public static final String REMINDER_J_MINUS_3 = "COLLECTION_REMINDER_J_MINUS_3";
    public static final String DEBIT_FAILED = "COLLECTION_DEBIT_FAILED";
    public static final String OVERDUE_J1 = "COLLECTION_OVERDUE_J1";
    public static final String NOTICE_J7 = "COLLECTION_NOTICE_J7";
    public static final String DEFAULT_NOTICE_J30 = "COLLECTION_DEFAULT_NOTICE_J30";
    public static final String PROMISE_BROKEN = "COLLECTION_PROMISE_BROKEN";
    public static final String LOAN_SETTLED = "LOAN_SETTLED";
    public static final String LOAN_WRITTEN_OFF = "LOAN_WRITTEN_OFF";

    private final OutboxEventRepository outbox;
    private final ObjectMapper json;

    public NotificationService(OutboxEventRepository outbox, ObjectMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    // ── Calendrier de relances (RG-COL-04) ────────────────────────────

    /** J-3 : rappel avant échéance. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reminderBeforeDue(Loan loan, RepaymentInstallment inst) {
        return enqueue("RepaymentInstallment", inst.getId(), REMINDER_J_MINUS_3, loan,
                "Rappel : l'échéance n°" + inst.getNumber() + " de votre prêt " + loan.getLoanNumber()
                        + " (" + money(inst.totalRemaining(), loan) + ") arrive à échéance le "
                        + inst.getDueDate() + ".");
    }

    /** J0 : le prélèvement du jour n'a pas abouti. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean debitFailed(Loan loan, RepaymentInstallment inst) {
        return enqueue("RepaymentInstallment", inst.getId(), DEBIT_FAILED, loan,
                "Le prélèvement de l'échéance n°" + inst.getNumber() + " ("
                        + money(inst.totalRemaining(), loan) + ") n'a pas abouti. "
                        + "Merci d'approvisionner votre compte de remboursement.");
    }

    /** J+1 : échéance impayée, ouverture du recouvrement. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean overdueJ1(Loan loan, RepaymentInstallment inst) {
        return enqueue("RepaymentInstallment", inst.getId(), OVERDUE_J1, loan,
                "Votre échéance n°" + inst.getNumber() + " du prêt " + loan.getLoanNumber()
                        + " est impayée depuis 1 jour. Un dossier de recouvrement est ouvert.");
    }

    /** J+7 : mise en demeure douce. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean softNoticeJ7(Loan loan, RepaymentInstallment inst) {
        return enqueue("RepaymentInstallment", inst.getId(), NOTICE_J7, loan,
                "Mise en demeure douce : l'échéance n°" + inst.getNumber() + " du prêt "
                        + loan.getLoanNumber() + " reste impayée (" + money(inst.totalRemaining(), loan)
                        + "). Régularisez sous 30 jours pour éviter le classement en défaut.");
    }

    /** J+30 : avis de défaut imminent. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean defaultNoticeJ30(Loan loan, RepaymentInstallment inst) {
        return enqueue("RepaymentInstallment", inst.getId(), DEFAULT_NOTICE_J30, loan,
                "Avis de défaut imminent : l'échéance n°" + inst.getNumber() + " du prêt "
                        + loan.getLoanNumber() + " n'est toujours pas réglée. "
                        + "Sans régularisation, votre prêt sera classé en défaut.");
    }

    /** Promesse de paiement non tenue : la tâche repart en recouvrement. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean promiseBroken(CollectionTask task) {
        return enqueue("CollectionTask", task.getId(), PROMISE_BROKEN, null,
                "La promesse de paiement du " + task.getPromiseDate()
                        + " n'a pas été honorée : votre dossier de recouvrement est réactivé.");
    }

    /** Prêt soldé : certificat de solde disponible. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean loanSettled(Loan loan) {
        return enqueue("Loan", loan.getId(), LOAN_SETTLED, loan,
                "Votre prêt " + loan.getLoanNumber() + " est intégralement remboursé. "
                        + "Votre certificat de solde est disponible.");
    }

    /** Passage en perte par un CREDIT_MANAGER. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean loanWrittenOff(Loan loan, String reason) {
        return enqueue("Loan", loan.getId(), LOAN_WRITTEN_OFF, loan,
                "Votre prêt " + loan.getLoanNumber() + " a été passé en perte ("
                        + reason + "). Contactez l'agence pour la suite.");
    }

    // ── Mécanique outbox ─────────────────────────────────────────────

    private boolean enqueue(String aggregateType, UUID aggregateId, String eventType,
                            Loan loan, String message) {
        if (outbox.existsByAggregateIdAndEventType(aggregateId, eventType)) {
            return false; // déjà programmé (rejeu)
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("message", message);
        if (loan != null) {
            payload.put("loanId", loan.getId());
            payload.put("loanNumber", loan.getLoanNumber());
            payload.put("customerId", loan.getCustomerId());
        }
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType(aggregateType);
        event.setAggregateId(aggregateId);
        event.setEventType(eventType);
        event.setPayload(json.writeValueAsString(payload));
        event.setStatus(OutboxEvent.Status.PENDING);
        outbox.save(event);
        return true;
    }

    private static String money(java.math.BigDecimal amount, Loan loan) {
        return amount.toPlainString() + " " + loan.getCurrency();
    }
}
