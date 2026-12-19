package com.wince.loancore.integration.infrastructure;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Circuit breaker simple (RG-INT-03) : après {@code failureThreshold}
 * échecs techniques consécutifs, le circuit s'ouvre {@code openDuration}
 * (les appels échouent immédiatement), puis un appel d'essai en
 * semi-ouvert referme le circuit en cas de succès.
 * Synchronisé : sûr pour les appels concurrents.
 */
public class CircuitBreaker {

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;

    private State state = State.CLOSED;
    private int consecutiveFailures;
    private Instant openedAt = Instant.EPOCH;

    public CircuitBreaker(int failureThreshold, Duration openDuration, Clock clock) {
        this.failureThreshold = failureThreshold;
        this.openDuration = openDuration;
        this.clock = clock;
    }

    public synchronized boolean allowRequest() {
        if (state == State.OPEN) {
            if (clock.instant().isAfter(openedAt.plus(openDuration))) {
                state = State.HALF_OPEN;
                return true;
            }
            return false;
        }
        return true;
    }

    public synchronized void recordSuccess() {
        consecutiveFailures = 0;
        state = State.CLOSED;
    }

    public synchronized void recordFailure() {
        consecutiveFailures++;
        if (state == State.HALF_OPEN || consecutiveFailures >= failureThreshold) {
            state = State.OPEN;
            openedAt = clock.instant();
        }
    }

    public synchronized State state() {
        return state;
    }
}
