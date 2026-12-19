package com.wince.loancore.compliance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Alerte AML crédit (RG-AML-01, table V10) : une par règle et par prêt
 * (contrainte unique), consultable par CREDIT_MANAGER, ADMIN et AUDITOR.
 */
@Entity
@Table(name = "aml_alert")
public class AmlAlert {

    public static final String EARLY_REPAYMENT_WITHIN_30_DAYS = "LOAN-AML-002";
    public static final String THIRD_PARTY_REPAYMENTS = "LOAN-AML-003";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "rule_code", nullable = false)
    private String ruleCode;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "loan_id", nullable = false)
    private UUID loanId;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "severity", nullable = false)
    private String severity;

    @Column(name = "status", nullable = false)
    private String status;

    @Column(name = "details")
    private String details;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (severity == null) {
            severity = "MEDIUM";
        }
        if (status == null) {
            status = "OPEN";
        }
    }

    public UUID getId() { return id; }
    public String getRuleCode() { return ruleCode; }
    public void setRuleCode(String ruleCode) { this.ruleCode = ruleCode; }
    public UUID getCustomerId() { return customerId; }
    public void setCustomerId(UUID customerId) { this.customerId = customerId; }
    public UUID getLoanId() { return loanId; }
    public void setLoanId(UUID loanId) { this.loanId = loanId; }
    public UUID getPaymentId() { return paymentId; }
    public void setPaymentId(UUID paymentId) { this.paymentId = paymentId; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }
    public Instant getCreatedAt() { return createdAt; }
}
