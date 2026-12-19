package com.wince.loancore.loan.infrastructure;

import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Prêts accordés (L5+). */
@Repository
public interface LoanRepository extends JpaRepository<Loan, UUID> {

    /**
     * Verrou pessimiste sur la ligne du prêt (RG-REP-07) : deux remboursements
     * simultanés sont sérialisés, exactement comme une exécution séquentielle.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM Loan l WHERE l.id = :id")
    Optional<Loan> findByIdForUpdate(@Param("id") UUID id);

    List<Loan> findByStatusIn(Collection<LoanStatus> statuses);

    List<Loan> findByCustomerId(UUID customerId);

    Optional<Loan> findByApplicationId(UUID applicationId);

    Optional<Loan> findByLoanNumber(String loanNumber);

    List<Loan> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    List<Loan> findByStatusOrderByCreatedAtAsc(LoanStatus status);

    /** Numéro de séquence de l'année (LN-AAAA-000001). */
    @Query("SELECT COUNT(l) FROM Loan l WHERE l.loanNumber LIKE :prefix")
    long countByLoanNumberPrefix(@Param("prefix") String prefix);
}
