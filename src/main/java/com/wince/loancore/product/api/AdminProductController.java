package com.wince.loancore.product.api;

import java.math.BigDecimal;

import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.domain.ProductType;
import com.wince.loancore.product.infrastructure.ProductRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/admin/products")
public class AdminProductController {

    @Autowired
    private ProductRepository productRepository;

    /** Créer un nouveau produit (admin). */
    @Operation(
            summary = "Créer un produit",
            description = "CRUD des produits par ADMIN ; un produit modifié crée une nouvelle version (valid_from)"
    )
    @ApiResponse(responseCode = "201", description = "Produ créé",
            content = @Content(schema = @Schema(implementation = Product.class)))
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Product create(@Valid @RequestBody Product product) {
        // Si valid_from n'est pas défini, on utilise aujourd'hui
        if (product.getValidFrom() == null) {
            product.setValidFrom(LocalDate.now());
        }
        return productRepository.save(product);
    }

    /** Récupérer un produit par son ID. */
    @Operation(summary = "Récupérer un produit par ID", description = "Produit par identifiant")
    @ApiResponse(responseCode = "200", description = "Trouvé",
            content = @Content(schema = @Schema(implementation = Product.class)))
    @GetMapping("/{id}")
    public Product getById(@PathVariable Long id) {
        return productRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Product"));
    }

    /** Mettre à jour un produit (crée une nouvelle version). */
    @Operation(summary = "Mettre à jour un produit", description = "Modification d'un produit crée une nouvelle version valid_from")
    @PutMapping("/{id}")
    public Product update(@PathVariable Long id, @Valid @RequestBody Product productDetails) {
        Product product = productRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Product"));
        product.setCode(productDetails.getCode());
        product.setName(productDetails.getName());
        product.setType(productDetails.getType());
        product.setCurrency(productDetails.getCurrency());
        product.setMinAmount(productDetails.getMinAmount());
        product.setMaxAmount(productDetails.getMaxAmount());
        product.setMinTermMonths(productDetails.getMinTermMonths());
        product.setMaxTermMonths(productDetails.getMaxTermMonths());
        product.setAnnualNominalRate(productDetails.getAnnualNominalRate());
        product.setAmortizationType(productDetails.getAmortizationType());
        product.setOriginationFeePercent(productDetails.getOriginationFeePercent());
        product.setOriginationFeeMin(productDetails.getOriginationFeeMin());
        product.setOriginationFeeMax(productDetails.getOriginationFeeMax());
        product.setInsuranceAnnualPercent(productDetails.getInsuranceAnnualPercent());
        product.setGracePeriodMonths(productDetails.getGracePeriodMonths());
        product.setMinKycLevel(productDetails.getMinKycLevel());
        product.setAutoApprovalMaxAmount(productDetails.getAutoApprovalMaxAmount());
        product.setEarlyRepaymentFeePercent(productDetails.getEarlyRepaymentFeePercent());
        product.setLatePenaltyDailyPercent(productDetails.getLatePenaltyDailyPercent());
        product.setLatePenaltyCapPercent(productDetails.getLatePenaltyCapPercent());
        product.setPenaltyGraceDays(productDetails.getPenaltyGraceDays());
        product.setActive(productDetails.isActive());
        product.setValidFrom(LocalDate.now()); // nouvelle version = aujourd'hui
        return productRepository.save(product);
    }

    /** Lister tous les produits actifs. */
    @Operation(summary = "Lister les produits actifs", description = "GET /products expose les produits actifs avec leurs bornes")
    @GetMapping("/active")
    public List<Product> listActive() {
        return productRepository.findAllActiveOrderByCode();
    }

    /** Lister les produits par type. */
    @Operation(summary = "Lister les produits par type", description = "Produits d'un type spécifique")
    @GetMapping("/type/{type}")
    public List<Product> findByType(@PathVariable String type) {
        return productRepository.findByTypeAndActiveTrue(ProductType.valueOf(type.toUpperCase()));
    }

    /** Rechercher par montant dans les bornes. */
    @Operation(summary = "Rechercher par montant", description = "Produits compatibles avec le montant demandé")
    @GetMapping("/amount/{amount}")
    public List<Product> findByAmount(@PathVariable String amount) {
        return productRepository.findByAmountInRange(new BigDecimal(amount));
    }

    /** Rechercher par durée dans les bornes. */
    @Operation(summary = "Rechercher par durée", description = "Produits compatibles avec la durée demandée")
    @GetMapping("/term/{term}")
    public List<Product> findByTerm(@PathVariable String term) {
        return productRepository.findByTermInRange(Integer.parseInt(term));
    }

    /** Rechercher par niveau KYC. */
    @Operation(summary = "Rechercher par KYC", description = "Produits autorisés pour le niveau KYC donné")
    @GetMapping("/kyc/{kycLevel}")
    public List<Product> findByKycLevel(@PathVariable String kycLevel) {
        return productRepository.findByKycLevel(kycLevel);
    }
}

/** Exception personnalisée pour ressource introuvable. */
class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String resource) {
        super("Ressource introuvable : " + resource);
    }
}