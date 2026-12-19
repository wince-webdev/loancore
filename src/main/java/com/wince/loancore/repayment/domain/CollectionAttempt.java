package com.wince.loancore.repayment.domain;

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
import java.time.LocalDate;
import java.util.UUID;

/**
 * Tentative d'auto-débit sur une échéance (RG-REP-03/04) :
 * jours J, J+1, J+3, J+7 après l'échéance, clé déterministe
 * `loan-{id}-inst-{n}-attempt-{k}` — jamais de double tentative le même jour.
 */
@Entity
@Table(name = "collection_attempt")
public class CollectionAttempt {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "loan_id", nullable = false)
    private UUID loanId;

    @Column(name = "installment_id", nullable = false)
    private UUID installmentId;

    /** 1 = jour J, 2 = J+1, 3 = J+3, 4 = J+7. */
    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "attempt_date", nullable = false)
    private LocalDate attemptDate;

    @Column(name = "idempotency_key", nullable = false, length = 96)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "result", nullable = false)
    private AttemptResult result;

    @Column(name = "amount", precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "fincore_posting_id")
    private UUID fincorePostingId;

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
    public UUID getInstallmentId() { return installmentId; }
    public void setInstallmentId(UUID installmentId) { this.installmentId = installmentId; }
    public int getAttemptNumber() { return attemptNumber; }
    public void setAttemptNumber(int attemptNumber) { this.attemptNumber = attemptNumber; }
    public LocalDate getAttemptDate() { return attemptDate; }
    public void setAttemptDate(LocalDate attemptDate) { this.attemptDate = attemptDate; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public AttemptResult getResult() { return result; }
    public void setResult(AttemptResult result) { this.result = result; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public UUID getFincorePostingId() { return fincorePostingId; }
    public void setFincorePostingId(UUID fincorePostingId) { this.fincorePostingId = fincorePostingId; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
