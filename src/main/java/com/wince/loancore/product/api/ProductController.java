package com.wince.loancore.product.api;

import com.wince.loancore.product.application.ProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Catalogue public des produits actifs (RG-PRD-02) — tous rôles authentifiés. */
@RestController
@RequestMapping("/api/v1/products")
@Tag(name = "Produits", description = "Catalogue des produits de crédit commercialisés")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @Operation(summary = "Lister les produits actifs",
            description = "Produits actifs avec leurs bornes (montant, durée), frais et taux")
    @GetMapping
    public List<ProductDtos.ProductResponse> listActive() {
        return productService.listActive();
    }
}
