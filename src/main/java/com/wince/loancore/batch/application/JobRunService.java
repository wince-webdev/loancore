package com.wince.loancore.batch.application;

import com.wince.loancore.batch.domain.JobRun;
import com.wince.loancore.batch.infrastructure.JobRunRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Garde d'idempotence des traitements quotidiens (RG-COL-07) : une journée
 * déjà {@code SUCCESS} (ou en cours) n'est jamais rejouée ; une exécution
 * {@code FAILED} peut être relancée, les gardes unitaires (références
 * externes, clés uniques) empêchant tout doublon.
 */
@Service
public class JobRunService {

    private final JobRunRepository jobs;
    private final Clock clock;

    public JobRunService(JobRunRepository jobs, Clock clock) {
        this.jobs = jobs;
        this.clock = clock;
    }

    /** Réserve la journée ; vide si elle est déjà faite ou en cours ailleurs. */
    @Transactional
    public Optional<JobRun> begin(String jobName, LocalDate businessDate) {
        int inserted = jobs.tryInsert(jobName, businessDate);
        JobRun run = jobs.findByJobNameAndBusinessDate(jobName, businessDate).orElseThrow();
        if (inserted == 1) {
            return Optional.of(run); // la journée vient d'être réservée par nous
        }
        if (run.getStatus() == JobRun.Status.FAILED) {
            run.setStatus(JobRun.Status.RUNNING);
            run.setStartedAt(clock.instant());
            run.setEndedAt(null);
            return Optional.of(jobs.save(run)); // relance d'une exécution en échec
        }
        // SUCCESS ou RUNNING (autre instance en cours) : ne pas rejouer.
        return Optional.empty();
    }

    @Transactional
    public void succeed(JobRun run, String statsJson) {
        run.setStatus(JobRun.Status.SUCCESS);
        run.setEndedAt(clock.instant());
        run.setStats(statsJson);
        jobs.save(run);
    }

    @Transactional
    public void fail(JobRun run) {
        run.setStatus(JobRun.Status.FAILED);
        run.setEndedAt(clock.instant());
        jobs.save(run);
    }
}
