package com.wince.loancore.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * Garde-fous des objets valeur du socle : {@link Money} (jamais de {@code float},
 * arrondi HALF_EVEN) et {@link Rate} (fraction décimale, précision explicite).
 */
class ValueObjectsTest {

    @Test
    void money_uses_half_even_rounding() {
        // EUR = 2 décimales. 0.125 → 0.12 (pair), 0.135 → 0.14 : arrondi bancaire.
        assertThat(Money.of("0.125", Currency.EUR).amount()).isEqualByComparingTo("0.12");
        assertThat(Money.of("0.135", Currency.EUR).amount()).isEqualByComparingTo("0.14");
    }

    @Test
    void money_addition_keeps_precision_and_currency() {
        Money a = Money.of("1000.00", Currency.EUR);
        Money b = Money.of("250.50", Currency.EUR);

        Money sum = a.plus(b);

        assertThat(sum.amount()).isEqualByComparingTo("1250.50");
        assertThat(sum.currency()).isEqualTo(Currency.EUR);
    }

    @Test
    void money_rejects_currency_mismatch() {
        Money eur = Money.of("10.00", Currency.EUR);

        assertThatThrownBy(() -> eur.plus(Money.of("5", Currency.XOF)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rate_of_percent_converts_to_fraction() {
        Rate rate = Rate.ofPercent("12");

        assertThat(rate.fraction()).isEqualByComparingTo("0.12");
        assertThat(rate.percent()).isEqualByComparingTo("12.000000");
    }

    @Test
    void rate_monthly_divides_by_twelve() {
        Rate annual = Rate.ofFraction("0.12");

        assertThat(annual.monthly()).isEqualByComparingTo("0.01");
    }

    @Test
    void rate_rejects_negative() {
        assertThatThrownBy(() -> Rate.ofFraction("-0.01"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
