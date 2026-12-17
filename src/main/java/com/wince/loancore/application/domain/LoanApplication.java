package com.wince.loancore.application.domain;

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
 * Demande de crédit (§7.2) — entité du workflow L3.
 * Le statut est un enum contraint par la machine à états
 * {@link ApplicationStatus} ; les montants sont en `NUMERIC(19,4)`.
 */
@Entity
@Table(name = "loan_application")
public class LoanApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "reference", nullable = false, unique = true)
    private String reference;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "requested_amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal requestedAmount;

    @Column(name = "requested_term_months", nullable = false)
    private int requestedTermMonths;

    @Column(name = "purpose")
    private String purpose;

    @Column(name = "disbursement_account_id")
    private UUID disbursementAccountId;

    @Column(name = "repayment_account_id")
    private UUID repaymentAccountId;

    @Column(name = "monthly_net_income", precision = 19, scale = 4)
    private BigDecimal monthlyNetIncome;

    @Column(name = "other_monthly_obligations", precision = 19, scale = 4)
    private BigDecimal otherMonthlyObligations;

    @Column(name = "employment_type")
    private String employmentType;

    @Column(name = "employer_name")
    private String employerName;

    @Column(name = "seniority_months")
    private Integer seniorityMonths;

    @Column(name = "kyc_level_snapshot")
    private String kycLevelSnapshot;

    @Column(name = "birth_date_snapshot")
    private LocalDate birthDateSnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ApplicationStatus status;

    @Column(name = "prepared_by")
    private UUID preparedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_decision")
    private Decision proposedDecision;

    @Column(name = "proposed_amount", precision = 19, scale = 4)
    private BigDecimal proposedAmount;

    @Column(name = "proposed_term_months")
    private Integer proposedTermMonths;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision")
    private Decision decision;

    @Column(name = "decision_reason")
    private String decisionReason;

    @Column(name = "approved_amount", precision = 19, scale = 4)
    private BigDecimal approvedAmount;

    @Column(name = "approved_term_months")
    private Integer approvedTermMonths;

    @Column(name = "needs_info_at")
    private Instant needsInfoAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = ApplicationStatus.DRAFT;
        }
    }

    /** Change de statut en vérifiant la machine à états (RG-APP-09). */
    public void transitionTo(ApplicationStatus target) {
        this.status = status.requireTransitionTo(target, reference);
    }

    /** Le client peut encore éditer le dossier (brouillon ou complément demandé). */
    public boolean isEditableByCustomer() {
        return status == ApplicationStatus.DRAFT || status == ApplicationStatus.NEEDS_INFO;
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public UUID getCustomerId() { return customerId; }
    public void setCustomerId(UUID customerId) { this.customerId = customerId; }
    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }
    public BigDecimal getRequestedAmount() { return requestedAmount; }
    public void setRequestedAmount(BigDecimal requestedAmount) { this.requestedAmount = requestedAmount; }
    public int getRequestedTermMonths() { return requestedTermMonths; }
    public void setRequestedTermMonths(int requestedTermMonths) { this.requestedTermMonths = requestedTermMonths; }
    public String getPurpose() { return purpose; }
    public void setPurpose(String purpose) { this.purpose = purpose; }
    public UUID getDisbursementAccountId() { return disbursementAccountId; }
    public void setDisbursementAccountId(UUID disbursementAccountId) { this.disbursementAccountId = disbursementAccountId; }
    public UUID getRepaymentAccountId() { return repaymentAccountId; }
    public void setRepaymentAccountId(UUID repaymentAccountId) { this.repaymentAccountId = repaymentAccountId; }
    public BigDecimal getMonthlyNetIncome() { return monthlyNetIncome; }
    public void setMonthlyNetIncome(BigDecimal monthlyNetIncome) { this.monthlyNetIncome = monthlyNetIncome; }
    public BigDecimal getOtherMonthlyObligations() { return otherMonthlyObligations; }
    public void setOtherMonthlyObligations(BigDecimal otherMonthlyObligations) { this.otherMonthlyObligations = otherMonthlyObligations; }
    public String getEmploymentType() { return employmentType; }
    public void setEmploymentType(String employmentType) { this.employmentType = employmentType; }
    public String getEmployerName() { return employerName; }
    public void setEmployerName(String employerName) { this.employerName = employerName; }
    public Integer getSeniorityMonths() { return seniorityMonths; }
    public void setSeniorityMonths(Integer seniorityMonths) { this.seniorityMonths = seniorityMonths; }
    public String getKycLevelSnapshot() { return kycLevelSnapshot; }
    public void setKycLevelSnapshot(String kycLevelSnapshot) { this.kycLevelSnapshot = kycLevelSnapshot; }
    public LocalDate getBirthDateSnapshot() { return birthDateSnapshot; }
    public void setBirthDateSnapshot(LocalDate birthDateSnapshot) { this.birthDateSnapshot = birthDateSnapshot; }
    public ApplicationStatus getStatus() { return status; }
    public void setStatus(ApplicationStatus status) { this.status = status; }
    public UUID getPreparedBy() { return preparedBy; }
    public void setPreparedBy(UUID preparedBy) { this.preparedBy = preparedBy; }
    public Decision getProposedDecision() { return proposedDecision; }
    public void setProposedDecision(Decision proposedDecision) { this.proposedDecision = proposedDecision; }
    public BigDecimal getProposedAmount() { return proposedAmount; }
    public void setProposedAmount(BigDecimal proposedAmount) { this.proposedAmount = proposedAmount; }
    public Integer getProposedTermMonths() { return proposedTermMonths; }
    public void setProposedTermMonths(Integer proposedTermMonths) { this.proposedTermMonths = proposedTermMonths; }
    public UUID getDecidedBy() { return decidedBy; }
    public void setDecidedBy(UUID decidedBy) { this.decidedBy = decidedBy; }
    public Decision getDecision() { return decision; }
    public void setDecision(Decision decision) { this.decision = decision; }
    public String getDecisionReason() { return decisionReason; }
    public void setDecisionReason(String decisionReason) { this.decisionReason = decisionReason; }
    public BigDecimal getApprovedAmount() { return approvedAmount; }
    public void setApprovedAmount(BigDecimal approvedAmount) { this.approvedAmount = approvedAmount; }
    public Integer getApprovedTermMonths() { return approvedTermMonths; }
    public void setApprovedTermMonths(Integer approvedTermMonths) { this.approvedTermMonths = approvedTermMonths; }
    public Instant getNeedsInfoAt() { return needsInfoAt; }
    public void setNeedsInfoAt(Instant needsInfoAt) { this.needsInfoAt = needsInfoAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(Instant submittedAt) { this.submittedAt = submittedAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public void setDecidedAt(Instant decidedAt) { this.decidedAt = decidedAt; }
}
