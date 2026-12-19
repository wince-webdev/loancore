package com.wince.loancore.notification.application;

import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.notification.infrastructure.OutboxEventRepository;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Relais de la file outbox : rejoue les événements PENDING vers la passerelle,
 * dans l'ordre de création. Une panne de passerelle n'interrompt jamais le
 * métier (CA-NTF-01) : l'événement est incrémenté puis rejeté au prochain tour.
 */
@Service
public class NotificationRelay {

    private static final Logger log = LoggerFactory.getLogger(NotificationRelay.class);

    private final OutboxEventRepository events;
    private final NotificationGateway gateway;
    private final TransactionTemplate tx;

    public NotificationRelay(OutboxEventRepository events,
                             NotificationGateway gateway,
                             org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.events = events;
        this.gateway = gateway;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** Traite tous les événements PENDING (appelé par le cron et par les tests). */
    public int processPending() {
        List<OutboxEvent> pending = events.findByStatusOrderByCreatedAtAsc(OutboxEvent.Status.PENDING);
        int sent = 0;
        for (OutboxEvent event : pending) {
            try {
                gateway.send(event);
                markSent(event);
                sent++;
            } catch (NotificationGateway.NotificationSendException ex) {
                markAttemptFailed(event);
                log.warn("Relais notification {} en attente (tentative {}) : {}",
                        event.getEventType(), event.getAttempts(), ex.getMessage());
            }
        }
        return sent;
    }

    private void markSent(OutboxEvent event) {
        tx.execute(status -> {
            OutboxEvent managed = events.findById(event.getId()).orElseThrow();
            managed.setStatus(OutboxEvent.Status.SENT);
            managed.setProcessedAt(Instant.now());
            events.save(managed);
            return null;
        });
    }

    private void markAttemptFailed(OutboxEvent event) {
        tx.execute(status -> {
            OutboxEvent managed = events.findById(event.getId()).orElseThrow();
            managed.setAttempts(managed.getAttempts() + 1);
            events.save(managed);
            return null;
        });
    }

    @Scheduled(fixedDelay = 30_000)
    public void scheduledRelay() {
        processPending();
    }
}
