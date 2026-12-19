package com.wince.loancore.notification.application;

import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.notification.infrastructure.OutboxEventRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Écrit un événement outbox dans la transaction courante (RG-NTF-01) :
 * la décision métier et la notification sont atomiques — si la transaction
 * échoue, aucun événement fantôme n'est rejoué.
 */
@Service
public class Outbox {

    private final OutboxEventRepository repository;

    public Outbox(OutboxEventRepository repository) {
        this.repository = repository;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent write(String aggregateType, UUID aggregateId,
                             String eventType, String payloadJson) {
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType(aggregateType);
        event.setAggregateId(aggregateId);
        event.setEventType(eventType);
        event.setPayload(payloadJson);
        event.setStatus(OutboxEvent.Status.PENDING);
        event.setAttempts(0);
        event.setCreatedAt(Instant.now());
        return repository.save(event);
    }
}
