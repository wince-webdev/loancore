package com.wince.loancore.repayment.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/**
 * Convention 30/360 du devis de solde (RG-EAR-01), vérifiée à la main :
 * chaque mois compte 30 jours et le 31 est ramené au 30.
 */
class EarlyRepaymentServiceTest {

    @Test
    void days360FollowsThirtyDayMonths() {
        // 19/01 → 03/02 : 30 (mois complet) + (3 − 19) = 14 jours.
        assertThat(EarlyRepaymentService.days360(
                LocalDate.of(2026, 1, 19), LocalDate.of(2026, 2, 3))).isEqualTo(14);
        // Un mois entier = 30 jours, quel que soit le mois réel.
        assertThat(EarlyRepaymentService.days360(
                LocalDate.of(2026, 1, 15), LocalDate.of(2026, 2, 15))).isEqualTo(30);
        // Le 31 est ramené au 30 : 31/01 → 28/02 = 30 + (28 − 30) = 28.
        assertThat(EarlyRepaymentService.days360(
                LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 28))).isEqualTo(28);
        // Une année pleine = 360.
        assertThat(EarlyRepaymentService.days360(
                LocalDate.of(2026, 3, 10), LocalDate.of(2027, 3, 10))).isEqualTo(360);
        assertThat(EarlyRepaymentService.days360(
                LocalDate.of(2026, 5, 5), LocalDate.of(2026, 5, 5))).isZero();
    }
}
