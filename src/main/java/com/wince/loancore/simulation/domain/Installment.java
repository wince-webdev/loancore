package com.wince.loancore.simulation.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Une ligne du tableau d'amortissement simulé (jamais persistée : la
 * simulation est sans écriture en base, RG-SIM / F-L3).
 *
 * <p>{@code feeDue} vaut toujours 0 dans l'échéancier : les frais de
 * dossier sont déduits du montant net versé au client (RG-DSB-01) et
 * figurent dans le résumé de la réponse, pas dans une échéance.</p>
 */
public record Installment(
        int number,
        LocalDate dueDate,
        BigDecimal capitalRemainingBegin,
        BigDecimal interestDue,
        BigDecimal principalDue,
        BigDecimal insuranceDue,
        BigDecimal feeDue,
        BigDecimal totalDue,
        BigDecimal capitalRemainingEnd) {
}
