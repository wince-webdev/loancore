package com.wince.loancore.reporting.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Instantané quotidien du portefeuille (RG-RPT-06, table V7) : un seul par
 * date ({@code UNIQUE (snapshot_date)}), pour tracer l'évolution des
 * indicateurs PAR30/PAR90 et des provisions.
 */
@Entity
@Table(name = "risk_snapshot")
public class RiskSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "snapshot_date", nullable = false, unique = true)
    private LocalDate snapshotDate;

    @Column(name = "total_outstanding", precision = 18, scale = 4, nullable = false)
    private BigDecimal totalOutstanding;

    @Column(name = "active_loans", nullable = false)
    private int activeLoans;

    @Column(name = "defaulted_loans", nullable = false)
    private int defaultedLoans;

    @Column(name = "par30", precision = 9, scale = 6, nullable = false)
    private BigDecimal par30;

    @Column(name = "par90", precision = 9, scale = 6, nullable = false)
    private BigDecimal par90;

    @Column(name = "provisions", precision = 18, scale = 4, nullable = false)
    private BigDecimal provisions;

    @Column(name = "by_class")
    private String byClass;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public UUID getId() { return id; }
    public LocalDate getSnapshotDate() { return snapshotDate; }
    public void setSnapshotDate(LocalDate snapshotDate) { this.snapshotDate = snapshotDate; }
    public BigDecimal getTotalOutstanding() { return totalOutstanding; }
    public void setTotalOutstanding(BigDecimal totalOutstanding) { this.totalOutstanding = totalOutstanding; }
    public int getActiveLoans() { return activeLoans; }
    public void setActiveLoans(int activeLoans) { this.activeLoans = activeLoans; }
    public int getDefaultedLoans() { return defaultedLoans; }
    public void setDefaultedLoans(int defaultedLoans) { this.defaultedLoans = defaultedLoans; }
    public BigDecimal getPar30() { return par30; }
    public void setPar30(BigDecimal par30) { this.par30 = par30; }
    public BigDecimal getPar90() { return par90; }
    public void setPar90(BigDecimal par90) { this.par90 = par90; }
    public BigDecimal getProvisions() { return provisions; }
    public void setProvisions(BigDecimal provisions) { this.provisions = provisions; }
    public String getByClass() { return byClass; }
    public void setByClass(String byClass) { this.byClass = byClass; }
    public Instant getCreatedAt() { return createdAt; }
}
