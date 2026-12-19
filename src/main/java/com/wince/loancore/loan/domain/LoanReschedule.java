package com.wince.loancore.loan.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Historique d'un rééchelonnement (RG-RES-01) : motif obligatoire, ancien et
 * nouvel échéancier rattachés au même prêt, ancien et nouveau taux.
 */
@Entity
@Table(name = "loan_reschedule")
public class LoanReschedule {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "loan_id", nullable = false)
    private UUID loanId;

    @Column(name = "reason", nullable = false)
    private String reason;

    @Column(name = "previous_term_months", nullable = false)
    private int previousTermMonths;

    @Column(name = "new_term_months", nullable = false)
    private int newTermMonths;

    @Column(name = "previous_rate", precision = 12, scale = 8, nullable = false)
    private BigDecimal previousRate;

    @Column(name = "new_rate", precision = 12, scale = 8, nullable = false)
    private BigDecimal newRate;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public UUID getLoanId() { return loanId; }
    public void setLoanId(UUID loanId) { this.loanId = loanId; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public int getPreviousTermMonths() { return previousTermMonths; }
    public void setPreviousTermMonths(int previousTermMonths) { this.previousTermMonths = previousTermMonths; }
    public int getNewTermMonths() { return newTermMonths; }
    public void setNewTermMonths(int newTermMonths) { this.newTermMonths = newTermMonths; }
    public BigDecimal getPreviousRate() { return previousRate; }
    public void setPreviousRate(BigDecimal previousRate) { this.previousRate = previousRate; }
    public BigDecimal getNewRate() { return newRate; }
    public void setNewRate(BigDecimal newRate) { this.newRate = newRate; }
    public UUID getCreatedBy() { return createdBy; }
    public void setCreatedBy(UUID createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
