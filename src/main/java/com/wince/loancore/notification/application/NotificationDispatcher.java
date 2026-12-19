package com.wince.loancore.notification.application;

import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.notification.infrastructure.OutboxEventRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Expéditeur de l'outbox (RG-NTF-01) : lit les événements {@code PENDING},
 * les remet à la passerelle, puis marque {@code SENT}.
 *
 * <p>CA-NTF-01 : si la passerelle échoue, l'exception est absorbée, la
 * tentative est comptée et l'événement <strong>reste PENDING</strong> pour
 * être rejoué au prochain passage - aucun traitement métier n'est
 * interrompu.</p>
 */
@Service
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final OutboxEventRepository outbox;
    private final NotificationGateway gateway;
    private final Clock clock;

    public NotificationDispatcher(OutboxEventRepository outbox, NotificationGateway gateway,
                                  Clock clock) {
        this.outbox = outbox;
        this.gateway = gateway;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 15_000)
    @Transactional
    public int dispatch() {
        int sent = 0;
        for (OutboxEvent event : outbox.findTop50ByStatusOrderByCreatedAtAsc(OutboxEvent.Status.PENDING)) {
            try {
                gateway.send(event);
                event.setStatus(OutboxEvent.Status.SENT);
                event.setProcessedAt(clock.instant());
                sent++;
            } catch (RuntimeException ex) {
                event.setAttempts(event.getAttempts() + 1);
                log.warn("Notification {} non envoyée (tentative {}) : {}",
                        event.getEventType(), event.getAttempts(), ex.getMessage());
            }
            outbox.save(event);
        }
        return sent;
    }
}
