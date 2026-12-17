package com.wince.loancore.application.infrastructure;

import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.domain.LoanApplication;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Accès aux demandes de crédit (workflow L3). */
@Repository
public interface LoanApplicationRepository extends JpaRepository<LoanApplication, UUID> {

    Optional<LoanApplication> findByReference(String reference);

    List<LoanApplication> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    /** Toutes les demandes (staff) éventuellement filtrées par statut. */
    @Query("SELECT la FROM LoanApplication la WHERE (:status IS NULL OR la.status = :status) "
            + "ORDER BY la.createdAt DESC")
    List<LoanApplication> findAllFiltered(@Param("status") ApplicationStatus status);

    /** RG-APP-08 : le client a-t-il déjà une demande active pour ce produit ? */
    boolean existsByCustomerIdAndProductIdAndStatusIn(
            UUID customerId, Long productId, Collection<ApplicationStatus> statuses);

    /** Demandes NEEDS_INFO en attente depuis plus de 15 jours (RG-APP-07). */
    List<LoanApplication> findByStatusAndNeedsInfoAtBefore(ApplicationStatus status, Instant before);
}
