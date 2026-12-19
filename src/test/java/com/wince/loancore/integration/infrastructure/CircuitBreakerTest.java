package com.wince.loancore.integration.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** CA-INT-02 : ouverture après 5 échecs, refermeture après succès en semi-ouvert. */
class CircuitBreakerTest {

    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant start) {
            this.instant = start;
        }

        void advance(Duration d) {
            instant = instant.plus(d);
        }

        @Override
        public Instant instant() {
            return instant;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }

    @Test
    void opensAfterFiveFailuresAndHalfOpenRecovers() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-17T10:00:00Z"));
        CircuitBreaker breaker = new CircuitBreaker(5, Duration.ofSeconds(30), clock);

        for (int i = 0; i < 4; i++) {
            assertThat(breaker.allowRequest()).isTrue();
            breaker.recordFailure();
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);

        breaker.recordFailure(); // 5e échec consécutif
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breaker.allowRequest()).isFalse();

        clock.advance(Duration.ofSeconds(31));
        assertThat(breaker.allowRequest()).isTrue(); // essai semi-ouvert
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        breaker.recordSuccess();
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.allowRequest()).isTrue();
    }

    @Test
    void halfOpenFailureReopens() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-17T10:00:00Z"));
        CircuitBreaker breaker = new CircuitBreaker(2, Duration.ofSeconds(30), clock);
        breaker.recordFailure();
        breaker.recordFailure();
        assertThat(breaker.allowRequest()).isFalse();

        clock.advance(Duration.ofSeconds(31));
        assertThat(breaker.allowRequest()).isTrue();
        breaker.recordFailure(); // l'essai échoue → réouverture immédiate
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
    }
}
