package com.wince.loancore.application.application;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Expiration quotidienne des NEEDS_INFO sans réponse depuis 15 jours
 * (RG-APP-07). Idempotent par construction (filtre sur le statut) ;
 * l'orchestration `job_run` complète arrive avec les batchs en L6.
 */
@Component
public class NeedsInfoExpiryScheduler {

    private final ApplicationService service;

    public NeedsInfoExpiryScheduler(ApplicationService service) {
        this.service = service;
    }

    @Scheduled(cron = "0 30 5 * * *", zone = "Africa/Porto-Novo")
    public void expire() {
        service.expireStaleNeedsInfo();
    }
}
