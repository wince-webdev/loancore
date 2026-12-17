package com.wince.loancore.product.application;

import com.wince.loancore.product.api.ProductDtos.ProductRequest;
import com.wince.loancore.product.api.ProductDtos.ProductResponse;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Catalogue de produits (F-L2).
 *
 * <p>RG-PRD-01 : un produit modifié crée une <strong>nouvelle version</strong>
 * ({@code valid_from}) et désactive l'ancienne — jamais d'UPDATE en place,
 * pour que les prêts déjà accordés conservent leurs conditions d'origine.</p>
 */
@Service
@Transactional
public class ProductService {

    private final ProductRepository repository;
    private final Clock clock;

    public ProductService(ProductRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** Produits actifs commercialisables (RG-PRD-02). */
    @Transactional(readOnly = true)
    public List<ProductResponse> listActive() {
        return repository.findAllActiveOrderByCode().stream().map(ProductResponse::from).toList();
    }

    /** Crée un produit (version initiale du jour). */
    public ProductResponse create(ProductRequest request) {
        validate(request);
        if (repository.findByCodeAndActiveTrue(request.code()).isPresent()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Un produit actif avec le code " + request.code() + " existe déjà.");
        }
        Product saved = repository.save(request.toEntity(nextFreeValidFrom(request.code(), LocalDate.now(clock))));
        return ProductResponse.from(saved);
    }

    /**
     * Modifie un produit en créant une nouvelle version : l'ancienne ligne
     * est désactivée, une nouvelle ligne active prend le relais.
     */
    public ProductResponse updateAsNewVersion(Long id, ProductRequest request) {
        validate(request);
        Product current = repository.findById(id)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Produit introuvable : " + id));
        repository.findByCodeAndActiveTrue(request.code())
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                            "Un produit actif avec le code " + request.code() + " existe déjà.");
                });
        current.setActive(false);
        repository.save(current);
        Product version = request.toEntity(nextFreeValidFrom(request.code(), LocalDate.now(clock)));
        return ProductResponse.from(repository.save(version));
    }

    /** Cohérence interne des bornes ; les violations sont des 400 structurés. */
    private void validate(ProductRequest r) {
        if (r.minAmount().compareTo(r.maxAmount()) > 0) {
            throw new LoanCoreException(ErrorCode.AMOUNT_OUT_OF_RANGE,
                    "minAmount doit être inférieur ou égal à maxAmount.");
        }
        if (r.minTermMonths() > r.maxTermMonths()) {
            throw new LoanCoreException(ErrorCode.TERM_OUT_OF_RANGE,
                    "minTermMonths doit être inférieur ou égal à maxTermMonths.");
        }
    }

    /** Première date ≥ {@code from} libre pour ce code (unicité code+valid_from). */
    private LocalDate nextFreeValidFrom(String code, LocalDate from) {
        LocalDate date = from;
        while (repository.existsByCodeAndValidFrom(code, date)) {
            date = date.plusDays(1);
        }
        return date;
    }
}
