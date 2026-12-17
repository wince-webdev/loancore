package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * Les 11 facteurs de la grille v1 (annexe B), un par classe (Strategy).
 * Les facteurs comportementaux déclarent `dependsOnBehavior` : en mode
 * dégradé (FinCore injoignable) ils sont marqués UNAVAILABLE (RG-SCO-08).
 */
public final class ScoringFactors {

    private ScoringFactors() {
    }

    /** Composition complète, dans l'ordre de l'annexe B. */
    public static List<ScoringFactor> all() {
        return List.of(
                new DtiAfterFactor(),
                new AverageBalanceFactor(),
                new IncomeRegularityFactor(),
                new InsufficientFundsFactor(),
                new IncomeCoherenceFactor(),
                new EmploymentTypeFactor(),
                new SeniorityFactor(),
                new RepaymentHistoryFactor(),
                new AccountAgeFactor(),
                new AgeFactor(),
                new KycLevelFactor());
    }

    private static String fmt(BigDecimal v) {
        return v == null ? "null"
                : v.setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** Taux d'endettement après prêt (250 pts). */
    public record DtiAfterFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.DTI_AFTER; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            BigDecimal v = in.debtToIncomeAfter() == null ? BigDecimal.ONE : in.debtToIncomeAfter();
            return def.evaluateNumeric(code(), v, fmt(v));
        }
    }

    /** Solde moyen / échéance totale (120 pts) — comportement FinCore. */
    public record AverageBalanceFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.AVERAGE_BALANCE_RATIO; }
        public boolean dependsOnBehavior() { return true; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            return def.evaluateNumeric(code(), in.averageBalanceRatio(), fmt(in.averageBalanceRatio()));
        }
    }

    /** Régularité des entrées (80 pts) — comportement FinCore. */
    public record IncomeRegularityFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.INCOME_REGULARITY; }
        public boolean dependsOnBehavior() { return true; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            return def.evaluateNumeric(code(), in.incomeRegularity(), fmt(in.incomeRegularity()));
        }
    }

    /** Nombre de refus pour solde insuffisant (50 pts) — comportement FinCore. */
    public record InsufficientFundsFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.INSUFFICIENT_FUNDS_REFUSALS; }
        public boolean dependsOnBehavior() { return true; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            BigDecimal v = BigDecimal.valueOf(in.insufficientFundsRefusals());
            return def.evaluateNumeric(code(), v, String.valueOf(in.insufficientFundsRefusals()));
        }
    }

    /** Cohérence revenu déclaré / entrées constatées (100 pts) — comportement FinCore. */
    public record IncomeCoherenceFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.INCOME_COHERENCE; }
        public boolean dependsOnBehavior() { return true; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            return def.evaluateNumeric(code(), in.incomeCoherenceRatio(), fmt(in.incomeCoherenceRatio()));
        }
    }

    /** Type d'emploi (80 pts) — catégoriel. */
    public record EmploymentTypeFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.EMPLOYMENT_TYPE; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            String raw = in.employmentType() == null ? "" : in.employmentType().toUpperCase(Locale.ROOT);
            // "INFORMEL" contient "FORMEL" : tester l'informel en premier.
            String category = raw.contains("INFORMEL") ? "INFORMEL"
                    : raw.contains("CDI") || raw.contains("FONCTION") || raw.contains("PUBLIC")
                    ? "PUBLIC_OR_CDI"
                    : raw.contains("CDD") ? "CDD"
                    : raw.contains("INDEPENDANT") || raw.contains("INDÉPENDANT") || raw.contains("FORMEL")
                            ? "INDEPENDANT_FORMEL" : "INFORMEL";
            return def.evaluateCategory(code(), category, in.employmentType());
        }
    }

    /** Ancienneté professionnelle en mois (70 pts). */
    public record SeniorityFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.SENIORITY; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            return def.evaluateNumeric(code(), BigDecimal.valueOf(in.seniorityMonths()),
                    in.seniorityMonths() + " mois");
        }
    }

    /** Historique de remboursement LoanCore (150 pts) — catégoriel. */
    public record RepaymentHistoryFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.REPAYMENT_HISTORY; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            String category = in.repaymentHistory() == null ? "NONE" : in.repaymentHistory().name();
            return def.evaluateCategory(code(), category, category);
        }
    }

    /** Ancienneté du compte en mois (40 pts) — comportement FinCore. */
    public record AccountAgeFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.ACCOUNT_AGE; }
        public boolean dependsOnBehavior() { return true; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            return def.evaluateNumeric(code(), BigDecimal.valueOf(in.accountAgeMonths()),
                    in.accountAgeMonths() + " mois");
        }
    }

    /** Âge (30 pts) — catégoriel : 25–55 = ADULT_MID, bords = ADULT_EDGE. */
    public record AgeFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.AGE; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            int age = in.ageYears();
            String category = age >= 25 && age <= 55 ? "ADULT_MID"
                    : (age >= 18 && age <= 24) || (age >= 56 && age <= 65) ? "ADULT_EDGE" : "OTHER";
            return def.evaluateCategory(code(), category, age + " ans");
        }
    }

    /** Niveau KYC (30 pts) — catégoriel. */
    public record KycLevelFactor() implements ScoringFactor {
        public FactorCode code() { return FactorCode.KYC_LEVEL; }
        public FactorEvaluation evaluate(ScoringInputs in, ScorecardDefinition.FactorDef def) {
            String level = in.kycLevel() == null ? "OTHER" : in.kycLevel().toUpperCase(Locale.ROOT);
            String category = level.contains("3") ? "LEVEL_3" : level.contains("2") ? "LEVEL_2" : "OTHER";
            return def.evaluateCategory(code(), category, in.kycLevel());
        }
    }
}
