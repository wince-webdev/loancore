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

    /** Comportement d'un compte sur la période (RG-L0-07, calculé par FinCore depuis le grand livre). */
    record BehaviorSummary(long accountAgeMonths, java.math.BigDecimal averageDailyBalance,
                           java.math.BigDecimal totalCredits, int monthsWithRecurringCredit,
                           java.math.BigDecimal creditsRegularity, long insufficientFundsRefusals) {
    }

    /** Résumé comportemental ; lève `CORE_BANKING_UNAVAILABLE` si FinCore est injoignable (mode dégradé L4). */
    BehaviorSummary behaviorSummary(UUID accountId, int months);

    // ── Postings (L5, RG-L0-03/05) ─────────────────────────────────────

    /** Une écriture équilibrée : compte client (`accountId`) ou compte système (`systemCode`). */
    record PostingEntry(String accountId, String systemCode, String direction,
                        java.math.BigDecimal amount, String currency) {
        public static PostingEntry debitSystem(String systemCode, java.math.BigDecimal amount, String currency) {
            return new PostingEntry(null, systemCode, "DEBIT", amount, currency);
        }

        public static PostingEntry creditAccount(UUID accountId, java.math.BigDecimal amount, String currency) {
            return new PostingEntry(accountId.toString(), null, "CREDIT", amount, currency);
        }

        public static PostingEntry debitAccount(UUID accountId, java.math.BigDecimal amount, String currency) {
            return new PostingEntry(accountId.toString(), null, "DEBIT", amount, currency);
        }

        public static PostingEntry creditSystem(String systemCode, java.math.BigDecimal amount, String currency) {
            return new PostingEntry(null, systemCode, "CREDIT", amount, currency);
        }
    }

    /** Demande de posting équilibré vers FinCore (types en liste blanche L0). */
    record PostingRequest(String type, String externalReference, String description,
                          java.util.List<PostingEntry> entries) {
    }

    /** Accusé FinCore d'un posting exécuté. */
    record PostingResult(UUID postingId, String externalReference, String status,
                         java.math.BigDecimal amount, String currency) {
    }

    /**
     * Exécute un posting idempotent (RG-DSB-02). Issue inconnue possible
     * (panne technique après exécution) : le rejeu avec la même clé est
     * sûr. Refus métier ⇒ {@link CoreBankingBusinessException}.
     */
    PostingResult createPosting(PostingRequest request, String idempotencyKey);

    /** Retrouve un posting par référence externe (réconciliation/reprise, RG-L0-05). */
    java.util.Optional<PostingResult> findPostingByExternalReference(String externalReference);
}
