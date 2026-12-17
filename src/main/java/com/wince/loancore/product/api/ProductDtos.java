package com.wince.loancore.product.api;

import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.domain.ProductType;
import com.wince.loancore.shared.domain.Currency;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/** DTOs du catalogue produits — l'entité JPA n'est jamais exposée (§3.2). */
public final class ProductDtos {

    private ProductDtos() {
    }

    /** Corps de création/modification d'un produit (ADMIN). Taux en fractions. */
    public record ProductRequest(
            @NotBlank(message = "Le code est obligatoire") String code,
            @NotBlank(message = "Le nom est obligatoire") String name,
            @NotNull(message = "Le type est obligatoire") ProductType type,
            @NotNull(message = "La devise est obligatoire") Currency currency,
            @NotNull(message = "Le montant minimum est obligatoire")
            @DecimalMin(value = "0.0001", message = "Le montant minimum doit être positif") BigDecimal minAmount,
            @NotNull(message = "Le montant maximum est obligatoire") BigDecimal maxAmount,
            @Min(value = 1, message = "La durée minimale est d'au moins 1 mois") int minTermMonths,
            @Min(value = 1, message = "La durée maximale est d'au moins 1 mois") int maxTermMonths,
            @NotNull(message = "Le taux nominal annuel est obligatoire")
            @DecimalMin(value = "0", message = "Le taux nominal ne peut pas être négatif") BigDecimal annualNominalRate,
            @NotNull(message = "Le type d'amortissement est obligatoire") AmortizationType amortizationType,
            BigDecimal originationFeePercent,
            BigDecimal originationFeeMin,
            BigDecimal originationFeeMax,
            BigDecimal insuranceAnnualPercent,
            @Min(value = 0, message = "Le différé ne peut pas être négatif") int gracePeriodMonths,
            @NotBlank(message = "Le niveau KYC minimal est obligatoire") String minKycLevel,
            BigDecimal autoApprovalMaxAmount,
            BigDecimal earlyRepaymentFeePercent,
            BigDecimal latePenaltyDailyPercent,
            BigDecimal latePenaltyCapPercent,
            @Min(value = 0, message = "Le délai de grâce pénalité ne peut pas être négatif") int penaltyGraceDays) {

        /** Nouvelle entité produit à partir du DTO (version courante). */
        public Product toEntity(LocalDate validFrom) {
            Product p = new Product();
            p.setCode(code);
            p.setName(name);
            p.setType(type);
            p.setCurrency(currency.name());
            p.setMinAmount(minAmount);
            p.setMaxAmount(maxAmount);
            p.setMinTermMonths(minTermMonths);
            p.setMaxTermMonths(maxTermMonths);
            p.setAnnualNominalRate(annualNominalRate);
            p.setAmortizationType(amortizationType);
            p.setOriginationFeePercent(originationFeePercent);
            p.setOriginationFeeMin(originationFeeMin);
            p.setOriginationFeeMax(originationFeeMax);
            p.setInsuranceAnnualPercent(insuranceAnnualPercent);
            p.setGracePeriodMonths(gracePeriodMonths);
            p.setMinKycLevel(minKycLevel);
            p.setAutoApprovalMaxAmount(autoApprovalMaxAmount);
            p.setEarlyRepaymentFeePercent(earlyRepaymentFeePercent);
            p.setLatePenaltyDailyPercent(latePenaltyDailyPercent);
            p.setLatePenaltyCapPercent(latePenaltyCapPercent);
            p.setPenaltyGraceDays(penaltyGraceDays);
            p.setActive(true);
            p.setValidFrom(validFrom);
            return p;
        }
    }

    /** Vue publique d'un produit (GET /api/v1/products, RG-PRD-02). */
    public record ProductResponse(
            Long id, String code, String name, ProductType type, String currency,
            BigDecimal minAmount, BigDecimal maxAmount, int minTermMonths, int maxTermMonths,
            BigDecimal annualNominalRate, AmortizationType amortizationType,
            BigDecimal originationFeePercent, BigDecimal originationFeeMin, BigDecimal originationFeeMax,
            BigDecimal insuranceAnnualPercent, int gracePeriodMonths, String minKycLevel,
            BigDecimal autoApprovalMaxAmount, LocalDate validFrom) {

        public static ProductResponse from(Product p) {
            return new ProductResponse(p.getId(), p.getCode(), p.getName(), p.getType(), p.getCurrency(),
                    p.getMinAmount(), p.getMaxAmount(), p.getMinTermMonths(), p.getMaxTermMonths(),
                    p.getAnnualNominalRate(), p.getAmortizationType(), p.getOriginationFeePercent(),
                    p.getOriginationFeeMin(), p.getOriginationFeeMax(), p.getInsuranceAnnualPercent(),
                    p.getGracePeriodMonths(), p.getMinKycLevel(), p.getAutoApprovalMaxAmount(), p.getValidFrom());
        }
    }
}
