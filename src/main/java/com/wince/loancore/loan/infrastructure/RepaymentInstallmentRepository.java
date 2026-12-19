package com.wince.loancore.loan.infrastructure;

import com.wince.loancore.loan.domain.RepaymentInstallment;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Échéances persistantes d'un prêt. */
@Repository
public interface RepaymentInstallmentRepository extends JpaRepository<RepaymentInstallment, UUID> {

    List<RepaymentInstallment> findByLoanIdOrderByNumberAsc(UUID loanId);

    boolean existsByLoanId(UUID loanId);

    void deleteByLoanId(UUID loanId);

    /** Échéances non soldées échues à la date donnée (recouvrement, tri par échéance). */
    List<RepaymentInstallment> findByDueDateLessThanEqualAndStatusNot(
            LocalDate dueDate, RepaymentInstallment.Status status);

    long countByLoanIdAndStatus(UUID loanId, RepaymentInstallment.Status status);
}
