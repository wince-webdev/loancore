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
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Prêt accordé (§7.3) — les conditions sont copiées du produit au moment
 * de l'octroi (RG-PRD-01) : un changement ultérieur du produit ne touche
 * jamais un prêt existant.
 */
@Entity
@Table(name = "loan")
public class Loan {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "loan_number", nullable = false, unique = true)
    private String loanNumber;

    @Column(name = "application_id", nullable = false, unique = true)
    private UUID applicationId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "principal", precision = 19, scale = 4, nullable = false)
    private BigDecimal principal;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Column(name = "annual_nominal_rate", precision = 12, scale = 8, nullable = false)
    private BigDecimal annualNominalRate;

    @Column(name = "term_months", nullable = false)
    private int termMonths;

    @Column(name = "grace_period_months", nullable = false)
    private int gracePeriodMonths;

    @Column(name = "first_due_date")
    private LocalDate firstDueDate;

    @Column(name = "maturity_date")
    private LocalDate maturityDate;

    @Column(name = "fee_amount", precision = 19, scale = 4, nullable = false)
    private BigDecimal feeAmount;

    @Column(name = "insurance_monthly", precision = 19, scale = 4, nullable = false)
    private BigDecimal insuranceMonthly;

    @Column(name = "teg", precision = 12, scale = 8)
    private BigDecimal teg;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private LoanStatus status;

    @Column(name = "disbursement_account_id", nullable = false)
    private UUID disbursementAccountId;

    @Column(name = "repayment_account_id", nullable = false)
    private UUID repaymentAccountId;

    @Column(name = "disbursed_at")
    private Instant disbursedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "days_past_due", nullable = false)
    private int daysPastDue;

    @Column(name = "risk_class", nullable = false)
    private String riskClass;

    @Column(name = "outstanding_principal", precision = 19, scale = 4, nullable = false)
    private BigDecimal outstandingPrincipal;

    @Column(name = "contract_sha256", length = 64)
    private String contractSha256;

    @Column(name = "contract_path")
    private String contractPath;

    @Column(name = "contract_valid_until")
    private LocalDate contractValidUntil;

    @Column(name = "signed_at")
    private Instant signedAt;

    /** Prêt rééchelonné (RG-RES-01) : marqué dans les rapports de risque. */
    @Column(name = "restructured", nullable = false)
    private boolean restructured;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = LoanStatus.CONTRACT_ISSUED;
        }
        if (riskClass == null) {
            riskClass = "PERFORMING";
        }
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getLoanNumber() { return loanNumber; }
    public void setLoanNumber(String loanNumber) { this.loanNumber = loanNumber; }
    public UUID getApplicationId() { return applicationId; }
    public void setApplicationId(UUID applicationId) { this.applicationId = applicationId; }
    public UUID getCustomerId() { return customerId; }
    public void setCustomerId(UUID customerId) { this.customerId = customerId; }
    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }
    public BigDecimal getPrincipal() { return principal; }
    public void setPrincipal(BigDecimal principal) { this.principal = principal; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public BigDecimal getAnnualNominalRate() { return annualNominalRate; }
    public void setAnnualNominalRate(BigDecimal annualNominalRate) { this.annualNominalRate = annualNominalRate; }
    public int getTermMonths() { return termMonths; }
    public void setTermMonths(int termMonths) { this.termMonths = termMonths; }
    public int getGracePeriodMonths() { return gracePeriodMonths; }
    public void setGracePeriodMonths(int gracePeriodMonths) { this.gracePeriodMonths = gracePeriodMonths; }
    public LocalDate getFirstDueDate() { return firstDueDate; }
    public void setFirstDueDate(LocalDate firstDueDate) { this.firstDueDate = firstDueDate; }
    public LocalDate getMaturityDate() { return maturityDate; }
    public void setMaturityDate(LocalDate maturityDate) { this.maturityDate = maturityDate; }
    public BigDecimal getFeeAmount() { return feeAmount; }
    public void setFeeAmount(BigDecimal feeAmount) { this.feeAmount = feeAmount; }
    public BigDecimal getInsuranceMonthly() { return insuranceMonthly; }
    public void setInsuranceMonthly(BigDecimal insuranceMonthly) { this.insuranceMonthly = insuranceMonthly; }
    public BigDecimal getTeg() { return teg; }
    public void setTeg(BigDecimal teg) { this.teg = teg; }
    public LoanStatus getStatus() { return status; }
    public void setStatus(LoanStatus status) { this.status = status; }
    public UUID getDisbursementAccountId() { return disbursementAccountId; }
    public void setDisbursementAccountId(UUID disbursementAccountId) { this.disbursementAccountId = disbursementAccountId; }
    public UUID getRepaymentAccountId() { return repaymentAccountId; }
    public void setRepaymentAccountId(UUID repaymentAccountId) { this.repaymentAccountId = repaymentAccountId; }
    public Instant getDisbursedAt() { return disbursedAt; }
    public void setDisbursedAt(Instant disbursedAt) { this.disbursedAt = disbursedAt; }
    public Instant getClosedAt() { return closedAt; }
    public void setClosedAt(Instant closedAt) { this.closedAt = closedAt; }
    public int getDaysPastDue() { return daysPastDue; }
    public void setDaysPastDue(int daysPastDue) { this.daysPastDue = daysPastDue; }
    public String getRiskClass() { return riskClass; }
    public void setRiskClass(String riskClass) { this.riskClass = riskClass; }
    public BigDecimal getOutstandingPrincipal() { return outstandingPrincipal; }
    public void setOutstandingPrincipal(BigDecimal outstandingPrincipal) { this.outstandingPrincipal = outstandingPrincipal; }
    public String getContractSha256() { return contractSha256; }
    public void setContractSha256(String contractSha256) { this.contractSha256 = contractSha256; }
    public String getContractPath() { return contractPath; }
    public void setContractPath(String contractPath) { this.contractPath = contractPath; }
    public LocalDate getContractValidUntil() { return contractValidUntil; }
    public void setContractValidUntil(LocalDate contractValidUntil) { this.contractValidUntil = contractValidUntil; }
    public Instant getSignedAt() { return signedAt; }
    public void setSignedAt(Instant signedAt) { this.signedAt = signedAt; }
    public boolean isRestructured() { return restructured; }
    public void setRestructured(boolean restructured) { this.restructured = restructured; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
