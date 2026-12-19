package com.wince.loancore.loan.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Écriture du sous-grand-livre de prêt (§7.3) — immuable (trigger V6).
 * Le capital restant ne diminue que par ces écritures (RG-REP-05).
 */
@Entity
@Table(name = "loan_ledger_entry")
public class LoanLedgerEntry {

    public enum EntryType {
        DISBURSEMENT, FEE, PRINCIPAL_PAYMENT, INTEREST_PAYMENT, INSURANCE_PAYMENT,
        PENALTY_ACCRUAL, PENALTY_PAYMENT, REVERSAL, WRITE_OFF
    }

    public enum Direction { DEBIT, CREDIT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "loan_id", nullable = false)
    private UUID loanId;

    @Column(name = "installment_id")
    private UUID installmentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false)
    private EntryType entryType;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false)
    private Direction direction;

    @Column(name = "amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal amount;

    @Column(name = "balance_principal_after", precision = 19, scale = 4, nullable = false)
    private BigDecimal balancePrincipalAfter;

    @Column(name = "fincore_posting_id")
    private UUID fincorePostingId;

    @Column(name = "external_reference")
    private String externalReference;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public Long getId() { return id; }
    public UUID getLoanId() { return loanId; }
    public void setLoanId(UUID loanId) { this.loanId = loanId; }
    public UUID getInstallmentId() { return installmentId; }
    public void setInstallmentId(UUID installmentId) { this.installmentId = installmentId; }
    public EntryType getEntryType() { return entryType; }
    public void setEntryType(EntryType entryType) { this.entryType = entryType; }
    public Direction getDirection() { return direction; }
    public void setDirection(Direction direction) { this.direction = direction; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public BigDecimal getBalancePrincipalAfter() { return balancePrincipalAfter; }
    public void setBalancePrincipalAfter(BigDecimal balancePrincipalAfter) { this.balancePrincipalAfter = balancePrincipalAfter; }
    public UUID getFincorePostingId() { return fincorePostingId; }
    public void setFincorePostingId(UUID fincorePostingId) { this.fincorePostingId = fincorePostingId; }
    public String getExternalReference() { return externalReference; }
    public void setExternalReference(String externalReference) { this.externalReference = externalReference; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
