package com.wince.loancore.product.infrastructure;

import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.domain.ProductType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * Repository for Product entity with query methods needed by the application.
 */
@Repository
public interface ProductRepository extends JpaRepository<Product, Long> {

    /** Trouver un produit actif par son code. */
    Optional<Product> findByCodeAndActiveTrue(String code);

    /** Trouver tous les produits actifs triés par code. */
    @Query("SELECT p FROM Product p WHERE p.active = true ORDER BY p.code")
    List<Product> findAllActiveOrderByCode();

    /** Trouver les produits dont le montant demandé est dans les bornes. */
    @Query("SELECT p FROM Product p WHERE p.active = true AND :amount >= p.minAmount AND :amount <= p.maxAmount")
    List<Product> findByAmountInRange(@Param("amount") BigDecimal amount);

    /** Trouver les produits dont la durée demandée est dans les bornes. */
    @Query("SELECT p FROM Product p WHERE p.active = true AND :term >= p.minTermMonths AND :term <= p.maxTermMonths")
    List<Product> findByTermInRange(@Param("term") int term);

    /** Trouver les produits KYC minimums suffisants. */
    @Query("SELECT p FROM Product p WHERE p.active = true AND p.minKycLevel <= :kycLevel")
    List<Product> findByKycLevel(@Param("kycLevel") String kycLevel);

    /** Trouver un produit par type et actif. */
    List<Product> findByTypeAndActiveTrue(ProductType type);

    /** Une version de ce code existe-t-elle déjà à cette date ? (versionnage RG-PRD-01) */
    boolean existsByCodeAndValidFrom(String code, java.time.LocalDate validFrom);

    /** Trouver les produits non archivés (active et valid_from <= maintenant). */
    @Query("SELECT p FROM Product p WHERE p.active = true AND p.validFrom <= CURRENT_DATE")
    List<Product> findCurrentActiveProducts();
}