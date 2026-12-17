package com.wince.loancore.integration.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

/**
 * Port de sortie vers FinCore (§5.1) — couche anticorruption :
 * aucun type FinCore ne fuit dans le domaine LoanCore.
 * Implémenté en L3 pour les lectures préalables (client, compte) ;
 * les postings et la résilience complète (retry, circuit breaker)
 * arrivent en L5 (RG-INT-01..07).
 */
public interface CoreBankingGateway {

    /** Identité minimale d'un client FinCore (RG-L0-06), sans pièce d'identité. */
    record CustomerSnapshot(UUID id, LocalDate birthDate, String kycLevel, String kycStatus, boolean adult) {
    }

    /** État d'un compte FinCore (RG-L0-08). */
    record AccountSnapshot(UUID id, UUID customerId, String currency, String status, BigDecimal balance) {
    }

    Optional<CustomerSnapshot> findCustomer(UUID customerId);

    Optional<AccountSnapshot> findAccount(UUID accountId);
}
