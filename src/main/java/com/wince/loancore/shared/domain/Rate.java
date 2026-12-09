package com.wince.loancore.shared.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Objet valeur représentant un taux d'intérêt, stocké comme <strong>fraction
 * décimale</strong> : {@code 0.12} signifie 12 % par an.
 *
 * <p><strong>Pourquoi une fraction et pas un pourcentage ?</strong> Pour que
 * les formules d'amortissement restent directes : {@code Capital × taux}.
 * Stocker 12,0 obligerait à diviser par 100 à chaque calcul — une source
 * d'erreur classique.</p>
 *
 * <p><strong>Arrondi / précision</strong> : toute division utilise un
 * {@link MathContext#DECIMAL64} explicite (jamais de division
 * {@code BigDecimal} sans contexte, qui lèverait {@code ArithmeticException}).
 * L'échelle de stockage est de 8 décimales, suffisante pour des taux annuels
 * exprimés au millionième près.</p>
 *
 * <p>Équivalent Symfony : un value object {@code Rate} immuable, jamais un
 * {@code float}.</p>
 *
 * @param value taux sous forme de fraction (0.12 = 12 %)
 */
public record Rate(BigDecimal value) {

    /** Contexte de division : 16 chiffres significatifs (≥ DECIMAL64). */
    private static final MathContext MC = MathContext.DECIMAL64;

    /** Échelle de stockage (8 décimales). */
    private static final int SCALE = 8;

    public Rate {
        Objects.requireNonNull(value, "Le taux ne peut pas être null");
        value = value.setScale(SCALE, RoundingMode.HALF_UP);
        if (value.signum() < 0) {
            throw new IllegalArgumentException("Un taux ne peut pas être négatif : " + value);
        }
    }

    /** Construit un taux depuis une fraction (0.12 = 12 %). */
    public static Rate ofFraction(BigDecimal fraction) {
        return new Rate(fraction);
    }

    /** Construit un taux depuis une fraction textuelle (ex. {@code "0.12"}). */
    public static Rate ofFraction(String fraction) {
        return new Rate(new BigDecimal(fraction.trim()));
    }

    /** Construit un taux depuis un pourcentage (12 → 0.12). */
    public static Rate ofPercent(BigDecimal percent) {
        Objects.requireNonNull(percent, "Le pourcentage ne peut pas être null");
        return new Rate(percent.divide(BigDecimal.valueOf(100), MC));
    }

    /** Construit un taux depuis un pourcentage textuel (ex. {@code "12"}). */
    public static Rate ofPercent(String percent) {
        return ofPercent(new BigDecimal(percent.trim()));
    }

    /** Taux nul — utile pour un produit sans frais d'assurance. */
    public static Rate zero() {
        return new Rate(BigDecimal.ZERO);
    }

    /** Fraction décimale du taux (0.12 pour 12 %). */
    public BigDecimal fraction() {
        return value;
    }

    /** Pourcentage du taux (12.000000 pour 12 %), pour l'affichage. */
    public BigDecimal percent() {
        return value.multiply(BigDecimal.valueOf(100), MC).setScale(6, RoundingMode.HALF_UP);
    }

    /**
     * Taux périodique mensuel = taux annuel / 12 (convention du projet,
     * RG-SIM-01 : {@code i = taux annuel nominal / 12}).
     */
    public BigDecimal monthly() {
        return value.divide(BigDecimal.valueOf(12), MC);
    }

    /** Vrai si le taux est strictement positif. */
    public boolean isPositive() {
        return value.signum() > 0;
    }

    /** Vrai si le taux est nul. */
    public boolean isZero() {
        return value.signum() == 0;
    }

    /** Produit du taux par un facteur (ex. capitalisation), avec précision. */
    public BigDecimal multiply(BigDecimal factor) {
        Objects.requireNonNull(factor, "Le facteur ne peut pas être null");
        return value.multiply(factor, MC);
    }
}
