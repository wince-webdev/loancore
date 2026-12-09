package com.wince.loancore.application.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Entité demande de crédit (loan_application).
 * §7.2 du cahier des charges : un client ne peut avoir qu'une demande active par produit.
 * L'instantané KYC et revenu est fige à la soumission.
 */
@Entity
@Table(name = "loan_application")
public class LoanApplication {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reference", unique = true, nullable = false)
    private String reference; // ex: LA-2026-000123

    @Column(name = "customer_id", nullable = false)
    private UUID customerId; // ID client FinCore

    @Column(name = "product_id", nullable = false)
    private Long productId; // ID produit

    @Column(name = "requested_amount", precision = 19, scale = 2)
    private BigDecimal requestedAmount; // montant demandé

    @Column(name = "requested_term_months", nullable = false)
    private int requestedTermMonths; // durée demandée

    @Column(name = "purpose")
    private String purpose; // motif du crédit

    @Column(name = "disbursement_account_id")
    private String disbursementAccountId; // compte de décaissement FinCore

    @Column(name = "repayment_account_id")
    private String repaymentAccountId; // compte de remboursement FinCore

    @Column(name = "monthly_net_income", precision = 19, scale = 2)
    private BigDecimal monthlyNetIncome; // revenu net mensuel déclaré

    @Column(name = "other_monthly_obligations", precision = 19, scale = 2)
    private BigDecimal otherMonthlyObligations; // autres engagements mensuels

    @Column(name = "employment_type")
    private String employmentType; // CDI, CDD, Indépendant, etc.

    @Column(name = "employer_name")
    private String employerName; // nom de l'employeur

    @Column(name = "seniority_months")
    private int seniorityMonths; // ancienneté en mois

    @Column(name = "kyc_level_snapshot", nullable = false)
    private String kycLevelSnapshot; // niveau KYC au moment de la soumission

    @Column(name = "birth_date_snapshot")
    private LocalDate birthDateSnapshot; // date de naissance au moment de la soumission

    @Column(name = "status", nullable = false)
    private String status; // DRAFT, SUBMITTED, SCORED, etc.

    @Column(name = "prepared_by")
    private String preparedBy; // UUID de l'analyste qui a préparé

    @Column(name = "decided_by")
    private String decidedBy; // UUID du décideur

    @Column(name = "decision")
    private String decision; // APPROVED ou REJECTED, NULL non décidé

    @Column(name = "approved_amount", precision = 19, scale = 2)
    private BigDecimal approvedAmount; // montant accordé

    @Column(name = "approved_term_months")
    private int approvedTermMonths; // durée accordée

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    // Getters and setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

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

    public String getDisbursementAccountId() { return disbursementAccountId; }
    public void setDisbursementAccountId(String disbursementAccountId) { this.disbursementAccountId = disbursementAccountId; }

    public String getRepaymentAccountId() { return repaymentAccountId; }
    public void setRepaymentAccountId(String repaymentAccountId) { this.repaymentAccountId = repaymentAccountId; }

    public BigDecimal getMonthlyNetIncome() { return monthlyNetIncome; }
    public void setMonthlyNetIncome(BigDecimal monthlyNetIncome) { this.monthlyNetIncome = monthlyNetIncome; }

    public BigDecimal getOtherMonthlyObligations() { return otherMonthlyObligations; }
    public void setOtherMonthlyObligations(BigDecimal otherMonthlyObligations) { this.otherMonthlyObligations = otherMonthlyObligations; }

    public String getEmploymentType() { return employmentType; }
    public void setEmploymentType(String employmentType) { this.employmentType = employmentType; }

    public String getEmployerName() { return employerName; }
    public void setEmployerName(String employerName) { this.employerName = employerName; }

    public int getSeniorityMonths() { return seniorityMonths; }
    public void setSeniorityMonths(int seniorityMonths) { this.seniorityMonths = seniorityMonths; }

    public String getKycLevelSnapshot() { return kycLevelSnapshot; }
    public void setKycLevelSnapshot(String kycLevelSnapshot) { this.kycLevelSnapshot = kycLevelSnapshot; }

    public LocalDate getBirthDateSnapshot() { return birthDateSnapshot; }
    public void setBirthDateSnapshot(LocalDate birthDateSnapshot) { this.birthDateSnapshot = birthDateSnapshot; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getPreparedBy() { return preparedBy; }
    public void setPreparedBy(String preparedBy) { this.preparedBy = preparedBy; }

    public String getDecidedBy() { return decidedBy; }
    public void setDecidedBy(String decidedBy) { this.decidedBy = decidedBy; }

    public String getDecision() { return decision; }
    public void setDecision(String decision) { this.decision = decision; }

    public BigDecimal getApprovedAmount() { return approvedAmount; }
    public void setApprovedAmount(BigDecimal approvedAmount) { this.approvedAmount = approvedAmount; }

    public int getApprovedTermMonths() { return approvedTermMonths; }
    public void setApprovedTermMonths(int approvedTermMonths) { this.approvedTermMonths = approvedTermMonths; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public LocalDateTime getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(LocalDateTime submittedAt) { this.submittedAt = submittedAt; }

    public LocalDateTime getDecidedAt() { return decidedAt; }
    public void setDecidedAt(LocalDateTime decidedAt) { this.decidedAt = decidedAt; }
}