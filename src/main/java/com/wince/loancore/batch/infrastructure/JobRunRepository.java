package com.wince.loancore.batch.infrastructure;

import com.wince.loancore.batch.domain.JobRun;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/** Exécutions des traitements planifiés (idempotence par jour métier). */
@Repository
public interface JobRunRepository extends JpaRepository<JobRun, java.util.UUID> {

    Optional<JobRun> findByJobNameAndBusinessDate(String jobName, LocalDate businessDate);

    /**
     * Réserve atomiquement la journée : {@code ON CONFLICT DO NOTHING} rend
     * la course entre deux instances inoffensive (une seule gagne).
     * @return 1 si la ligne a été créée, 0 si elle existait déjà
     */
    @Modifying
    @Query(value = """
            INSERT INTO job_run (job_name, business_date, status)
            VALUES (:jobName, :businessDate, 'RUNNING')
            ON CONFLICT (job_name, business_date) DO NOTHING
            """, nativeQuery = true)
    int tryInsert(@Param("jobName") String jobName, @Param("businessDate") LocalDate businessDate);
}
