package com.wince.loancore.reporting.infrastructure;

import com.wince.loancore.reporting.domain.InterestAccrual;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/** Courus d'intérêts quotidiens (L9). */
@Repository
public interface InterestAccrualRepository extends JpaRepository<InterestAccrual, UUID> {

    boolean existsByLoanIdAndAccrualDate(UUID loanId, LocalDate accrualDate);

    List<InterestAccrual> findByLoanIdOrderByAccrualDateAsc(UUID loanId);
}
