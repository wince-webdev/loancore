package com.wince.loancore.application.infrastructure;

import com.wince.loancore.application.domain.LoanApplication;
import com.wince.loancore.application.domain.ApplicationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Repository for LoanApplication entity with query methods needed by the application.
 */
@Repository
public interface LoanApplicationRepository extends JpaRepository<LoanApplication, Long> {

    /** Trouver une demande par référence unique. */
    Optional<LoanApplication> findByReference(String reference);

    /** Trouver une demande par ID client et produit (un client = une demande active par produit). */
    @Query("SELECT la FROM LoanApplication la WHERE la.customerId = :customerId AND la.productId = :productId AND la.status IN ('ACTIVE', 'SCORED', 'APPROVED')")
    Optional<LoanApplication> findActiveByCustomerAndProduct(@Param("customerId") UUID customerId, @Param("productId") Long productId);

    /** Trouver toutes les demandes d'un client. */
    @Query("SELECT la FROM LoanApplication la WHERE la.customerId = :customerId ORDER BY la.createdAt DESC")
    List<LoanApplication> findByCustomerId(@Param("customerId") UUID customerId);

    /** Trouver les demandes en statut DRAFT. */
    @Query("SELECT la FROM LoanApplication la WHERE la.status = 'DRAFT' ORDER BY la.createdAt DESC")
    List<LoanApplication> findAllDrafts();

    /** Trouver les demandes en attente scoring. */
    @Query("SELECT la FROM LoanApplication la WHERE la.status = 'SUBMITTED' ORDER BY la.createdAt DESC")
    List<LoanApplication> findAllSubmitted();

    /** Trouver les demandes récentes (derniers jours) pour le workflow. */
    @Query("SELECT la FROM LoanApplication la WHERE la.status = :status AND la.created_at >= CURRENT_DATE - 30")
    List<LoanApplication> findByStatusAndRecent(@Param("status") String status, @Param("businessDate") LocalDate businessDate);

    /** Vérifier si un client a déjà une demande active pour ce produit. */
    boolean existsByCustomerIdAndProductIdAndStatusIn(UUID customerId, Long productId, String... statuses);
}