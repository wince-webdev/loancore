package com.wince.loancore.product.api;

import com.wince.loancore.product.application.ProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administration du catalogue (RG-PRD-01) — rôle ADMIN uniquement (§6).
 * Une modification crée une nouvelle version du produit.
 */
@RestController
@RequestMapping("/api/v1/admin/products")
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin — produits", description = "Gestion versionnée du catalogue (ADMIN)")
public class AdminProductController {

    private final ProductService productService;

    public AdminProductController(ProductService productService) {
        this.productService = productService;
    }

    @Operation(summary = "Créer un produit")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductDtos.ProductResponse create(@Valid @RequestBody ProductDtos.ProductRequest request) {
        return productService.create(request);
    }

    @Operation(summary = "Modifier un produit",
            description = "Crée une nouvelle version (valid_from) et désactive l'ancienne")
    @PutMapping("/{id}")
    public ProductDtos.ProductResponse update(@PathVariable Long id,
                                              @Valid @RequestBody ProductDtos.ProductRequest request) {
        return productService.updateAsNewVersion(id, request);
    }
}
