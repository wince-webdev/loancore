package com.wince.loancore.simulation.service;

import com.wince.loancore.admin.infrastructure.SystemParamRepository;
import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.simulation.domain.SimulationRequest;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.domain.SimulationTerms;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestre une simulation (F-L3) : résolution des conditions (produit ou
 * saisie explicite), contrôle des bornes du produit (CA-PRD-01) et du
 * plafond d'usure (RG-SIM-07), puis délégation au calculateur pur.
 *
 * <p>Aucune écriture en base : la simulation ne persiste rien.</p>
 */
@Service
@Transactional(readOnly = true)
public class SimulationService {

    static final String USURY_CAP_KEY = "usury_rate_cap";

    private final ProductRepository productRepository;
    private final SystemParamRepository systemParams;
    private final Clock clock;

    public SimulationService(ProductRepository productRepository,
                             SystemParamRepository systemParams, Clock clock) {
        this.productRepository = productRepository;
        this.systemParams = systemParams;
        this.clock = clock;
    }

    /** Simule un crédit et rejette si le TEG dépasse le plafond d'usure. */
    public SimulationResponse simulate(SimulationRequest request) {
        SimulationTerms terms = resolve(request);
        SimulationResponse response = AmortizationCalculator.compute(terms);
        checkUsury(response);
        return response;
    }

    /** Compare jusqu'à 3 scénarios côte à côte (RG-SIM-09). */
    public List<SimulationResponse> compare(List<SimulationRequest> scenarios) {
        if (scenarios == null || scenarios.isEmpty() || scenarios.size() > 3) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "La comparaison accepte entre 1 et 3 scénarios.");
        }
        return scenarios.stream().map(this::simulate).toList();
    }

    private SimulationTerms resolve(SimulationRequest r) {
        Currency currency = r.currency() != null ? r.currency() : Currency.XOF;
        LocalDate firstDue = r.firstDueDate() != null ? r.firstDueDate()
                : LocalDate.now(clock).plusMonths(1);
        int grace = r.gracePeriodMonths() != null ? r.gracePeriodMonths() : 0;

        if (r.productId() != null) {
            Product p = productRepository.findById(r.productId())
                    .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                            "Produit introuvable : " + r.productId()));
            if (!p.isActive()) {
                throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Le produit " + p.getCode() + " n'est plus commercialisé.");
            }
            if (r.termMonths() == null) {
                throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "termMonths est obligatoire pour simuler un produit.");
            }
            if (r.principal().compareTo(p.getMinAmount()) < 0 || r.principal().compareTo(p.getMaxAmount()) > 0) {
                throw new LoanCoreException(ErrorCode.AMOUNT_OUT_OF_RANGE,
                        "Le montant " + r.principal() + " est hors des bornes du produit " + p.getCode()
                                + " [" + p.getMinAmount() + " ; " + p.getMaxAmount() + "].",
                        Map.of("minAmount", p.getMinAmount(), "maxAmount", p.getMaxAmount()));
            }
            if (r.termMonths() < p.getMinTermMonths() || r.termMonths() > p.getMaxTermMonths()) {
                throw new LoanCoreException(ErrorCode.TERM_OUT_OF_RANGE,
                        "La durée " + r.termMonths() + " mois est hors des bornes du produit " + p.getCode()
                                + " [" + p.getMinTermMonths() + " ; " + p.getMaxTermMonths() + "] mois.",
                        Map.of("minTermMonths", p.getMinTermMonths(), "maxTermMonths", p.getMaxTermMonths()));
            }
            Currency productCurrency = Currency.valueOf(p.getCurrency());
            BigDecimal fee = AmortizationCalculator.originationFee(r.principal(),
                    p.getOriginationFeePercent(), p.getOriginationFeeMin(), p.getOriginationFeeMax(),
                    productCurrency.scale());
            return new SimulationTerms(r.principal(), p.getAnnualNominalRate(), r.termMonths(),
                    p.getAmortizationType(), p.getGracePeriodMonths(), fee,
                    p.getInsuranceAnnualPercent() != null ? p.getInsuranceAnnualPercent() : BigDecimal.ZERO,
                    productCurrency, firstDue);
        }

        Currency explicitCurrency = currency;
        BigDecimal feePercent = r.originationFeePercent() != null ? r.originationFeePercent() : BigDecimal.ZERO;
        BigDecimal fee = AmortizationCalculator.originationFee(r.principal(), feePercent,
                r.originationFeeMin(), r.originationFeeMax(), explicitCurrency.scale());
        return new SimulationTerms(r.principal(), r.annualNominalRate(), r.termMonths(),
                r.amortizationType() != null ? r.amortizationType() : AmortizationType.ANNUITY,
                grace, fee,
                r.insuranceAnnualPercent() != null ? r.insuranceAnnualPercent() : BigDecimal.ZERO,
                explicitCurrency, firstDue);
    }

    /** RG-SIM-07 : un TEG au-delà du plafond paramétré rejette l'offre. */
    private void checkUsury(SimulationResponse response) {
        systemParams.decimalValue(USURY_CAP_KEY).ifPresent(cap -> {
            if (response.teg().compareTo(cap) > 0) {
                throw new LoanCoreException(ErrorCode.USURY_CAP_EXCEEDED,
                        "Le TEG de " + response.teg() + " dépasse le plafond d'usure de " + cap + ".",
                        Map.of("teg", response.teg(), "usuryRateCap", cap));
            }
        });
    }
}
