package com.wince.loancore.scoring.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wince.loancore.scoring.domain.FactorCode;
import com.wince.loancore.scoring.domain.ScorecardDefinition;
import com.wince.loancore.scoring.domain.ScorecardDefinition.Band;
import com.wince.loancore.scoring.domain.ScorecardDefinition.Direction;
import com.wince.loancore.scoring.domain.ScorecardDefinition.FactorDef;
import com.wince.loancore.scoring.domain.ScoringContext;
import com.wince.loancore.scoring.domain.ScoringInputs;
import com.wince.loancore.scoring.domain.ScoringInputs.RepaymentHistory;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CA-SCO-01 : tableau de profils (15+) avec score/grade/recommandation
 * attendus — grille reconstruite ici depuis l'annexe B du cahier.
 * CA-SCO-02 : déterminisme (mêmes entrées = même résultat).
 */
class ScoringEngineTest {

    private static Band le(String max, int pts) {
        return new Band(new BigDecimal(max), pts, "<= " + max);
    }

    private static Band ge(String min, int pts) {
        return new Band(new BigDecimal(min), pts, ">= " + min);
    }

    private static Band rest(int pts) {
        return new Band(null, pts, "reste");
    }

    private static ScorecardDefinition annexBDefinition() {
        Map<FactorCode, FactorDef> f = Map.ofEntries(
                Map.entry(FactorCode.DTI_AFTER, new FactorDef(Direction.LE, 250,
                        List.of(le("0.15", 250), le("0.25", 200), le("0.33", 130), le("0.40", 60), rest(0)), Map.of())),
                Map.entry(FactorCode.AVERAGE_BALANCE_RATIO, new FactorDef(Direction.GE, 120,
                        List.of(ge("5", 120), ge("3", 90), ge("1.5", 50), ge("0.5", 20), rest(0)), Map.of())),
                Map.entry(FactorCode.INCOME_REGULARITY, new FactorDef(Direction.LE, 80,
                        List.of(le("0.15", 80), le("0.30", 50), le("0.50", 20), rest(0)), Map.of())),
                Map.entry(FactorCode.INSUFFICIENT_FUNDS_REFUSALS, new FactorDef(Direction.LE, 50,
                        List.of(le("0", 50), le("2", 25), rest(0)), Map.of())),
                Map.entry(FactorCode.INCOME_COHERENCE, new FactorDef(Direction.GE, 100,
                        List.of(ge("0.9", 100), ge("0.7", 60), ge("0.5", 20), rest(0)), Map.of())),
                Map.entry(FactorCode.EMPLOYMENT_TYPE, new FactorDef(null, 80, List.of(),
                        Map.of("PUBLIC_OR_CDI", 80, "CDD", 50, "INDEPENDANT_FORMEL", 50, "INFORMEL", 25))),
                Map.entry(FactorCode.SENIORITY, new FactorDef(Direction.GE, 70,
                        List.of(ge("60", 70), ge("24", 50), ge("12", 30), rest(10)), Map.of())),
                Map.entry(FactorCode.REPAYMENT_HISTORY, new FactorDef(null, 150, List.of(),
                        Map.of("NONE", 70, "CLEAN", 150, "LATE_LE_30", 90, "LATE_GT_30", 0))),
                Map.entry(FactorCode.ACCOUNT_AGE, new FactorDef(Direction.GE, 40,
                        List.of(ge("24", 40), ge("12", 30), ge("6", 15), rest(5)), Map.of())),
                Map.entry(FactorCode.AGE, new FactorDef(null, 30, List.of(),
                        Map.of("ADULT_MID", 30, "ADULT_EDGE", 15, "OTHER", 0))),
                Map.entry(FactorCode.KYC_LEVEL, new FactorDef(null, 30, List.of(),
                        Map.of("LEVEL_3", 30, "LEVEL_2", 20, "OTHER", 0))));
        return new ScorecardDefinition(f);
    }

    private static ScoringInputs excellent() {
        return new ScoringInputs(new BigDecimal("0.10"), new BigDecimal("6"), new BigDecimal("0.10"), 0,
                new BigDecimal("0.95"), "CDI", 72, RepaymentHistory.CLEAN, 36, 40, "LEVEL_3", true);
    }

    private static ScoringContext cleanCtx() {
        return new ScoringContext(40, 41, "LEVEL_3", "LEVEL_2", false, 0,
                new BigDecimal("0.10"), new BigDecimal("0.50"), true, false, 65);
    }

    private static ScoringContext ctx(int age, int ageAtMaturity, String kyc, boolean deflt, int dpd,
                                      String dti, boolean accountActive, boolean duplicate) {
        return new ScoringContext(age, ageAtMaturity, kyc, "LEVEL_2", deflt, dpd,
                new BigDecimal(dti), new BigDecimal("0.50"), accountActive, duplicate, 65);
    }

    private final ScoringEngine engine = new ScoringEngine();
    private final ScorecardDefinition def = annexBDefinition();

    private ScoringEngine.Outcome run(ScoringInputs in, ScoringContext c) {
        return engine.evaluate(in, def, c, new BigDecimal("1000000"), new BigDecimal("1000000"), null);
    }

    // ── CA-SCO-01 : profils ────────────────────────────────────────────

    @Test
    void profileExcellentScores1000AndAutoApproves() {
        var o = run(excellent(), cleanCtx());
        assertThat(o.score()).isEqualTo(1000);
        assertThat(o.grade()).isEqualTo("A");
        assertThat(o.recommendation()).isEqualTo("AUTO_APPROVE");
        assertThat(o.knockouts()).isEmpty();
    }

    @Test
    void profileGoodAboveAutoApprovalCapGoesManual() {
        var in = excellent();
        var o = engine.evaluate(in, def, cleanCtx(), new BigDecimal("2000000"),
                new BigDecimal("1000000"), null);
        assertThat(o.grade()).isEqualTo("A");
        assertThat(o.recommendation()).isEqualTo("MANUAL_REVIEW");
    }

    @Test
    void profileMidScoresGradeC() {
        // 130+50+20+25+20+50+30+150+15+15+20 = 525 → C
        var in = new ScoringInputs(new BigDecimal("0.30"), new BigDecimal("2"), new BigDecimal("0.40"), 1,
                new BigDecimal("0.60"), "CDD", 18, RepaymentHistory.CLEAN, 8, 22, "LEVEL_2", true);
        var o = run(in, ctx(22, 23, "LEVEL_2", false, 0, "0.30", true, false));
        assertThat(o.score()).isEqualTo(525);
        assertThat(o.grade()).isEqualTo("C");
        assertThat(o.recommendation()).isEqualTo("MANUAL_REVIEW");
    }

    @Test
    void profileWeakScoresGradeDWithSupervisorReason() {
        // 130+50+20+25+20+50+30+70(NONE)+15+15+20 = 445 → D
        var in = new ScoringInputs(new BigDecimal("0.30"), new BigDecimal("2"), new BigDecimal("0.40"), 1,
                new BigDecimal("0.60"), "CDD", 18, RepaymentHistory.NONE, 8, 22, "LEVEL_2", true);
        var o = run(in, ctx(22, 23, "LEVEL_2", false, 0, "0.30", true, false));
        assertThat(o.score()).isEqualTo(445);
        assertThat(o.grade()).isEqualTo("D");
        assertThat(o.reasonCodes()).contains("SUPERVISOR_REVIEW_REQUIRED");
    }

    @Test
    void profileBadScoresGradeEAutoReject() {
        // 0+0+0+0+0+25+10+70+5+30+20 = 160 → E
        var in = new ScoringInputs(new BigDecimal("0.45"), new BigDecimal("0.3"), new BigDecimal("0.80"), 5,
                new BigDecimal("0.30"), "Informel", 3, RepaymentHistory.NONE, 2, 30, "LEVEL_2", true);
        var o = run(in, ctx(30, 31, "LEVEL_2", false, 0, "0.45", true, false));
        assertThat(o.score()).isEqualTo(160);
        assertThat(o.grade()).isEqualTo("E");
        assertThat(o.recommendation()).isEqualTo("AUTO_REJECT");
    }

    @Test
    void knockoutAgeMin() {
        var o = run(excellent(), ctx(17, 18, "LEVEL_2", false, 0, "0.10", true, false));
        assertThat(o.knockouts()).containsExactly("KO-AGE-MIN");
        assertThat(o.recommendation()).isEqualTo("AUTO_REJECT");
    }

    @Test
    void knockoutAgeMax() {
        var o = run(excellent(), ctx(60, 70, "LEVEL_2", false, 0, "0.10", true, false));
        assertThat(o.knockouts()).containsExactly("KO-AGE-MAX");
    }

    @Test
    void knockoutKyc() {
        var o = run(excellent(), ctx(40, 41, "LEVEL_1", false, 0, "0.10", true, false));
        assertThat(o.knockouts()).containsExactly("KO-KYC");
    }

    @Test
    void knockoutDti() {
        var o = run(excellent(), ctx(40, 41, "LEVEL_2", false, 0, "0.55", true, false));
        assertThat(o.knockouts()).containsExactly("KO-DTI");
    }

    @Test
    void knockoutAccountFrozen() {
        var o = run(excellent(), ctx(40, 41, "LEVEL_2", false, 0, "0.10", false, false));
        assertThat(o.knockouts()).containsExactly("KO-ACCOUNT");
    }

    @Test
    void knockoutDuplicate() {
        var o = run(excellent(), ctx(40, 41, "LEVEL_2", false, 0, "0.10", true, true));
        assertThat(o.knockouts()).containsExactly("KO-DUPLICATE");
    }

    @Test
    void knockoutActiveDefaultAndDpd() {
        var o1 = run(excellent(), ctx(40, 41, "LEVEL_2", true, 0, "0.10", true, false));
        assertThat(o1.knockouts()).contains("KO-ACTIVE-DEFAULT");
        var o2 = run(excellent(), ctx(40, 41, "LEVEL_2", false, 45, "0.10", true, false));
        assertThat(o2.knockouts()).contains("KO-DPD");
    }

    @Test
    void multipleKnockoutsAccumulate() {
        var o = run(excellent(), ctx(17, 18, "LEVEL_1", false, 0, "0.55", false, false));
        assertThat(o.knockouts()).containsExactlyInAnyOrder(
                "KO-AGE-MIN", "KO-KYC", "KO-DTI", "KO-ACCOUNT");
    }

    @Test
    void degradedModeForcesManualReviewAndMarksUnavailable() {
        var in = new ScoringInputs(new BigDecimal("0.10"), null, null, 0, null,
                "CDI", 72, RepaymentHistory.CLEAN, 0, 40, "LEVEL_3", false);
        var o = run(in, cleanCtx());
        assertThat(o.degraded()).isTrue();
        assertThat(o.recommendation()).isEqualTo("MANUAL_REVIEW");
        assertThat(o.reasonCodes()).contains("DEGRADED-FINCORE");
        assertThat(o.evaluations()).filteredOn(e -> !e.unavailable()).hasSize(6);
        // 250 (DTI) + 80 (emploi) + 70 (ancienneté) + 150 (historique) + 30 (âge) + 30 (KYC) = 610
        assertThat(o.score()).isEqualTo(610);
    }

    @Test
    void counterProposalSignalWhenRequestedAboveEligible() {
        var o = engine.evaluate(excellent(), def, cleanCtx(), new BigDecimal("2000000"),
                new BigDecimal("1000000"), new BigDecimal("1200000"));
        assertThat(o.recommendation()).isEqualTo("MANUAL_REVIEW");
        assertThat(o.reasonCodes()).contains("COUNTER_PROPOSAL");
    }

    @Test
    void lateHistoryZeroPoints() {
        var in = new ScoringInputs(new BigDecimal("0.10"), new BigDecimal("6"), new BigDecimal("0.10"), 0,
                new BigDecimal("0.95"), "CDI", 72, RepaymentHistory.LATE_GT_30, 36, 40, "LEVEL_3", true);
        var o = run(in, cleanCtx());
        assertThat(o.score()).isEqualTo(850); // 1000 − 150
        assertThat(o.grade()).isEqualTo("A");
    }

    /** CA-SCO-02 : déterminisme strict. */
    @Test
    void deterministicSameInputsSameOutcome() {
        var in = excellent();
        var ctx = cleanCtx();
        var o1 = run(in, ctx);
        var o2 = run(in, ctx);
        assertThat(o2).isEqualTo(o1);
    }

    @Test
    void reasonCodesStartWithWeakestFactors() {
        var in = new ScoringInputs(new BigDecimal("0.45"), new BigDecimal("0.3"), new BigDecimal("0.80"), 5,
                new BigDecimal("0.30"), "Informel", 3, RepaymentHistory.NONE, 2, 30, "LEVEL_2", true);
        var o = run(in, ctx(30, 31, "LEVEL_2", false, 0, "0.45", true, false));
        assertThat(o.reasonCodes()).isNotEmpty();
        assertThat(o.reasonCodes().get(0)).contains("DTI_AFTER");
    }
}
