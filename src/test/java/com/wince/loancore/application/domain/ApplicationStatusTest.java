package com.wince.loancore.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wince.loancore.shared.domain.LoanCoreException;
import org.junit.jupiter.api.Test;

/** Machine à états de la demande (§5.3 / RG-APP-09). */
class ApplicationStatusTest {

    @Test
    void happyPathTransitions() {
        assertThat(ApplicationStatus.DRAFT.canTransitionTo(ApplicationStatus.SUBMITTED)).isTrue();
        assertThat(ApplicationStatus.SUBMITTED.canTransitionTo(ApplicationStatus.SCORED)).isTrue();
        assertThat(ApplicationStatus.SUBMITTED.canTransitionTo(ApplicationStatus.UNDER_REVIEW)).isTrue();
        assertThat(ApplicationStatus.SUBMITTED.canTransitionTo(ApplicationStatus.NEEDS_INFO)).isTrue();
        assertThat(ApplicationStatus.SCORED.canTransitionTo(ApplicationStatus.AUTO_REJECTED)).isTrue();
        assertThat(ApplicationStatus.SCORED.canTransitionTo(ApplicationStatus.APPROVED)).isTrue();
        assertThat(ApplicationStatus.UNDER_REVIEW.canTransitionTo(ApplicationStatus.NEEDS_INFO)).isTrue();
        assertThat(ApplicationStatus.NEEDS_INFO.canTransitionTo(ApplicationStatus.UNDER_REVIEW)).isTrue();
        assertThat(ApplicationStatus.NEEDS_INFO.canTransitionTo(ApplicationStatus.EXPIRED)).isTrue();
        assertThat(ApplicationStatus.UNDER_REVIEW.canTransitionTo(ApplicationStatus.REJECTED)).isTrue();
    }

    @Test
    void illegalTransitionsThrow409() {
        assertThatThrownBy(() -> ApplicationStatus.DRAFT.requireTransitionTo(ApplicationStatus.APPROVED, "LA-1"))
                .isInstanceOf(LoanCoreException.class)
                .extracting(ex -> ((LoanCoreException) ex).errorCode().name())
                .isEqualTo("ILLEGAL_STATE_TRANSITION");
        assertThat(ApplicationStatus.APPROVED.canTransitionTo(ApplicationStatus.REJECTED)).isFalse();
        assertThat(ApplicationStatus.REJECTED.canTransitionTo(ApplicationStatus.UNDER_REVIEW)).isFalse();
        assertThat(ApplicationStatus.EXPIRED.canTransitionTo(ApplicationStatus.DRAFT)).isFalse();
        assertThat(ApplicationStatus.AUTO_REJECTED.canTransitionTo(ApplicationStatus.UNDER_REVIEW)).isFalse();
    }

    @Test
    void activeStatusesMatchPartialUniqueIndex() {
        assertThat(ApplicationStatus.activeStatuses())
                .containsExactlyInAnyOrder(ApplicationStatus.SUBMITTED, ApplicationStatus.SCORED,
                        ApplicationStatus.UNDER_REVIEW, ApplicationStatus.NEEDS_INFO);
        assertThat(ApplicationStatus.DRAFT.isActive()).isFalse();
        assertThat(ApplicationStatus.APPROVED.isActive()).isFalse();
    }
}
