package com.wince.loancore.shared.domain;

/**
 * Devises supportées par LoanCore (cohérentes avec FinCore).
 *
 * <p>Chaque devise porte son <strong>échelle</strong> : le nombre de décimales
 * autorisées. XOF n'a pas de sous-unité pratique (0 décimale), EUR et USD en
 * ont 2. Cette information pilote l'arrondi de {@link Money}.</p>
 */
public enum Currency {

    /** Franc CFA (BCEAO) — 0 décimale, monnaie par défaut du projet. */
    XOF(0),

    /** Euro — 2 décimales. */
    EUR(2),

    /** Dollar américain — 2 décimales. */
    USD(2);

    private final int scale;

    Currency(int scale) {
        this.scale = scale;
    }

    /** Nombre de décimales autorisées pour cette devise (0, 2…). */
    public int scale() {
        return scale;
    }
}
