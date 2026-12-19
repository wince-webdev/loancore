package com.wince.loancore.notification.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.notification.infrastructure.OutboxEventRepository;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * CA-NTF-01 : une panne de la passerelle n'interrompt rien et laisse
 * l'événement PENDING pour un rejeu ; un succès le marque SENT.
 */
class NotificationDispatcherTest {

    private OutboxEvent event() {
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType("Test");
        event.setAggregateId(UUID.randomUUID());
        event.setEventType("TEST_NOTIFICATION");
        event.setPayload("{\"message\":\"test\"}");
        event.setStatus(OutboxEvent.Status.PENDING);
        return event;
    }

    @Test
    void gatewayFailureKeepsEventPendingForReplay() {
        OutboxEventRepository repository = mock(OutboxEventRepository.class);
        OutboxEvent event = event();
        when(repository.findTop50ByStatusOrderByCreatedAtAsc(OutboxEvent.Status.PENDING))
                .thenReturn(List.of(event));
        NotificationGateway failing = e -> {
            throw new IllegalStateException("passerelle en panne");
        };

        int sent = new NotificationDispatcher(repository, failing, Clock.systemUTC()).dispatch();

        assertThat(sent).isZero();
        assertThat(event.getStatus()).isEqualTo(OutboxEvent.Status.PENDING);
        assertThat(event.getAttempts()).isEqualTo(1);
        verify(repository).save(event);
    }

    @Test
    void successMarksEventSent() {
        OutboxEventRepository repository = mock(OutboxEventRepository.class);
        OutboxEvent event = event();
        when(repository.findTop50ByStatusOrderByCreatedAtAsc(OutboxEvent.Status.PENDING))
                .thenReturn(List.of(event));

        int sent = new NotificationDispatcher(repository, e -> { }, Clock.systemUTC()).dispatch();

        assertThat(sent).isEqualTo(1);
        assertThat(event.getStatus()).isEqualTo(OutboxEvent.Status.SENT);
        assertThat(event.getProcessedAt()).isNotNull();
        verify(repository).save(event);
    }
}
