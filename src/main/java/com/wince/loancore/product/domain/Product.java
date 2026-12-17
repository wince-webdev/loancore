package com.wince.loancore.product.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Entité produit de crédit (loan_product).
 * Identique à la table décrite au §7.1 du cahier des charges.
 * Versionnée : tout produit modifié crée une nouvelle version (valid_from).
 */
@Entity
@Table(name = "loan_product",
        uniqueConstraints = @UniqueConstraint(name = "uq_loan_product_code_valid_from",
                columnNames = {"code", "valid_from"}))
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", nullable = false)
    private String code;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false)
    private ProductType type;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Column(name = "min_amount", nullable = false)
    private BigDecimal minAmount;

    @Column(name = "max_amount", nullable = false)
    private BigDecimal maxAmount;

    @Column(name = "min_term_months", nullable = false)
    private int minTermMonths;

    @Column(name = "max_term_months", nullable = false)
    private int maxTermMonths;

    @Column(name = "annual_nominal_rate", nullable = false)
    private BigDecimal annualNominalRate;

    @Enumerated(EnumType.STRING)
    @Column(name = "amortization_type", nullable = false)
    private AmortizationType amortizationType;

    @Column(name = "origination_fee_percent", precision = 5, scale = 2)
    private BigDecimal originationFeePercent;

    @Column(name = "origination_fee_min")
    private BigDecimal originationFeeMin;

    @Column(name = "origination_fee_max")
    private BigDecimal originationFeeMax;

    @Column(name = "insurance_annual_percent", precision = 5, scale = 2)
    private BigDecimal insuranceAnnualPercent;

    @Column(name = "grace_period_months")
    private int gracePeriodMonths;

    @Column(name = "min_kyc_level", nullable = false)
    private String minKycLevel;

    @Column(name = "auto_approval_max_amount")
    private BigDecimal autoApprovalMaxAmount;

    @Column(name = "early_repayment_fee_percent", precision = 5, scale = 2)
    private BigDecimal earlyRepaymentFeePercent;

    @Column(name = "late_penalty_daily_percent", precision = 5, scale = 2)
    private BigDecimal latePenaltyDailyPercent;

    @Column(name = "late_penalty_cap_percent", precision = 5, scale = 2)
    private BigDecimal latePenaltyCapPercent;

    @Column(name = "penalty_grace_days")
    private int penaltyGraceDays;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    // Getters and setters (JPA requires default constructor)
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public ProductType getType() { return type; }
    public void setType(ProductType type) { this.type = type; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public BigDecimal getMinAmount() { return minAmount; }
    public void setMinAmount(BigDecimal minAmount) { this.minAmount = minAmount; }

    public BigDecimal getMaxAmount() { return maxAmount; }
    public void setMaxAmount(BigDecimal maxAmount) { this.maxAmount = maxAmount; }

    public int getMinTermMonths() { return minTermMonths; }
    public void setMinTermMonths(int minTermMonths) { this.minTermMonths = minTermMonths; }

    public int getMaxTermMonths() { return maxTermMonths; }
    public void setMaxTermMonths(int maxTermMonths) { this.maxTermMonths = maxTermMonths; }

    public BigDecimal getAnnualNominalRate() { return annualNominalRate; }
    public void setAnnualNominalRate(BigDecimal annualNominalRate) { this.annualNominalRate = annualNominalRate; }

    public AmortizationType getAmortizationType() { return amortizationType; }
    public void setAmortizationType(AmortizationType amortizationType) { this.amortizationType = amortizationType; }

    public BigDecimal getOriginationFeePercent() { return originationFeePercent; }
    public void setOriginationFeePercent(BigDecimal originationFeePercent) { this.originationFeePercent = originationFeePercent; }

    public BigDecimal getOriginationFeeMin() { return originationFeeMin; }
    public void setOriginationFeeMin(BigDecimal originationFeeMin) { this.originationFeeMin = originationFeeMin; }

    public BigDecimal getOriginationFeeMax() { return originationFeeMax; }
    public void setOriginationFeeMax(BigDecimal originationFeeMax) { this.originationFeeMax = originationFeeMax; }

    public BigDecimal getInsuranceAnnualPercent() { return insuranceAnnualPercent; }
    public void setInsuranceAnnualPercent(BigDecimal insuranceAnnualPercent) { this.insuranceAnnualPercent = insuranceAnnualPercent; }

    public int getGracePeriodMonths() { return gracePeriodMonths; }
    public void setGracePeriodMonths(int gracePeriodMonths) { this.gracePeriodMonths = gracePeriodMonths; }

    public String getMinKycLevel() { return minKycLevel; }
    public void setMinKycLevel(String minKycLevel) { this.minKycLevel = minKycLevel; }

    public BigDecimal getAutoApprovalMaxAmount() { return autoApprovalMaxAmount; }
    public void setAutoApprovalMaxAmount(BigDecimal autoApprovalMaxAmount) { this.autoApprovalMaxAmount = autoApprovalMaxAmount; }

    public BigDecimal getEarlyRepaymentFeePercent() { return earlyRepaymentFeePercent; }
    public void setEarlyRepaymentFeePercent(BigDecimal earlyRepaymentFeePercent) { this.earlyRepaymentFeePercent = earlyRepaymentFeePercent; }

    public BigDecimal getLatePenaltyDailyPercent() { return latePenaltyDailyPercent; }
    public void setLatePenaltyDailyPercent(BigDecimal latePenaltyDailyPercent) { this.latePenaltyDailyPercent = latePenaltyDailyPercent; }

    public BigDecimal getLatePenaltyCapPercent() { return latePenaltyCapPercent; }
    public void setLatePenaltyCapPercent(BigDecimal latePenaltyCapPercent) { this.latePenaltyCapPercent = latePenaltyCapPercent; }

    public int getPenaltyGraceDays() { return penaltyGraceDays; }
    public void setPenaltyGraceDays(int penaltyGraceDays) { this.penaltyGraceDays = penaltyGraceDays; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public LocalDate getValidFrom() { return validFrom; }
    public void setValidFrom(LocalDate validFrom) { this.validFrom = validFrom; }
}