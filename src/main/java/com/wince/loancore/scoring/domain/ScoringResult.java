package com.wince.loancore.scoring.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Résultat de scoring persisté (§7.2) — table immuable (trigger V4).
 * Le moteur qui la remplit arrive en L4 ; l'entité est déclarée dès L3
 * pour le endpoint de lecture du détail de score.
 */
@Entity
@Table(name = "scoring_result")
public class ScoringResult {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "application_id", nullable = false)
    private UUID applicationId;

    @Column(name = "scorecard_version_id")
    private UUID scorecardVersionId;

    @Column(name = "score", nullable = false)
    private int score;

    @Column(name = "grade", nullable = false)
    private String grade;

    @Column(name = "recommendation", nullable = false)
    private String recommendation;

    @Column(name = "max_eligible_amount", precision = 19, scale = 4)
    private BigDecimal maxEligibleAmount;

    @Column(name = "debt_to_income_after", precision = 12, scale = 8)
    private BigDecimal debtToIncomeAfter;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "factors", columnDefinition = "jsonb", nullable = false)
    private String factors;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "reason_codes", columnDefinition = "jsonb", nullable = false)
    private String reasonCodes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "knockouts", columnDefinition = "jsonb", nullable = false)
    private String knockouts;

    @Column(name = "computed_at", nullable = false)
    private Instant computedAt;

    @PrePersist
    void onCompute() {
        if (computedAt == null) {
            computedAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getApplicationId() { return applicationId; }
    public void setApplicationId(UUID applicationId) { this.applicationId = applicationId; }
    public UUID getScorecardVersionId() { return scorecardVersionId; }
    public void setScorecardVersionId(UUID scorecardVersionId) { this.scorecardVersionId = scorecardVersionId; }
    public int getScore() { return score; }
    public void setScore(int score) { this.score = score; }
    public String getGrade() { return grade; }
    public void setGrade(String grade) { this.grade = grade; }
    public String getRecommendation() { return recommendation; }
    public void setRecommendation(String recommendation) { this.recommendation = recommendation; }
    public BigDecimal getMaxEligibleAmount() { return maxEligibleAmount; }
    public void setMaxEligibleAmount(BigDecimal maxEligibleAmount) { this.maxEligibleAmount = maxEligibleAmount; }
    public BigDecimal getDebtToIncomeAfter() { return debtToIncomeAfter; }
    public void setDebtToIncomeAfter(BigDecimal debtToIncomeAfter) { this.debtToIncomeAfter = debtToIncomeAfter; }
    public String getFactors() { return factors; }
    public void setFactors(String factors) { this.factors = factors; }
    public String getReasonCodes() { return reasonCodes; }
    public void setReasonCodes(String reasonCodes) { this.reasonCodes = reasonCodes; }
    public String getKnockouts() { return knockouts; }
    public void setKnockouts(String knockouts) { this.knockouts = knockouts; }
    public Instant getComputedAt() { return computedAt; }
}
