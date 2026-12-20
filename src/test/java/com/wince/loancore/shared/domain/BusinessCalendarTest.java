package com.wince.loancore.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Calendrier bancaire : week-ends, fêtes fixes et fêtes mobiles (Pâques). */
class BusinessCalendarTest {

    @Test
    void easterIsComputedCorrectly() {
        assertThat(BusinessCalendar.easterSunday(2026)).isEqualTo(LocalDate.of(2026, 4, 5));
        assertThat(BusinessCalendar.easterSunday(2027)).isEqualTo(LocalDate.of(2027, 3, 28));
        assertThat(BusinessCalendar.easterSunday(2025)).isEqualTo(LocalDate.of(2025, 4, 20));
    }

    @Test
    void weekendsAndFixedHolidaysAreNotBusinessDays() {
        assertThat(BusinessCalendar.isBusinessDay(LocalDate.of(2026, 12, 19))).isFalse(); // samedi
        assertThat(BusinessCalendar.isBusinessDay(LocalDate.of(2026, 12, 20))).isFalse(); // dimanche
        assertThat(BusinessCalendar.isBusinessDay(LocalDate.of(2027, 1, 1))).isFalse();   // Nouvel An
        assertThat(BusinessCalendar.isBusinessDay(LocalDate.of(2026, 8, 1))).isFalse();   // fête nationale
    }

    @Test
    void easterDerivedHolidaysAreNotBusinessDays() {
        // 2026 : Pâques 05/04 → lundi 06/04 ; Ascension 14/05 ; Pentecôte 25/05.
        assertThat(BusinessCalendar.holidays(2026))
                .contains(LocalDate.of(2026, 4, 6), LocalDate.of(2026, 5, 14), LocalDate.of(2026, 5, 25));
    }

    @Test
    void previousOrSameSkipsHolidayAndWeekend() {
        // 01/01/2027 (vendredi férié) → jeudi 31/12/2026.
        assertThat(BusinessCalendar.previousOrSameBusinessDay(LocalDate.of(2027, 1, 1)))
                .isEqualTo(LocalDate.of(2026, 12, 31));
        // Depuis le jeudi 31/12, le prochain jour ouvré saute le férié et le week-end.
        assertThat(BusinessCalendar.nextBusinessDay(LocalDate.of(2026, 12, 31)))
                .isEqualTo(LocalDate.of(2027, 1, 4));
    }
}
