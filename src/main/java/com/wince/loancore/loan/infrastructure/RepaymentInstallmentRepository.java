package com.wince.loancore.loan.infrastructure;

import com.wince.loancore.loan.domain.RepaymentInstallment;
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
}
