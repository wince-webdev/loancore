package com.wince.loancore.application.api;

import com.wince.loancore.integration.domain.CoreBankingGateway;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Faux FinCore pour les tests L3 : remplace l'adaptateur HTTP
 * (`@Primary`) par des instantanés en mémoire, configurables par test.
 */
@TestConfiguration
public class FakeCoreBankingGatewayConfig {

    /** Implémentation factice pilotable depuis les tests. */
    public static class FakeGateway implements CoreBankingGateway {
        final Map<UUID, CustomerSnapshot> customers = new ConcurrentHashMap<>();
        final Map<UUID, AccountSnapshot> accounts = new ConcurrentHashMap<>();
        final Map<UUID, BehaviorSummary> behaviors = new ConcurrentHashMap<>();
        public volatile boolean failBehavior;

        // ── Postings simulés (L5) ──────────────────────────────────────
        public enum PostingMode { SUCCESS, BUSINESS_409, UNAVAILABLE, TIMEOUT_AFTER_EXECUTE }

        public volatile PostingMode postingMode = PostingMode.SUCCESS;
        /** Code métier renvoyé en mode BUSINESS_409 (ex. ACCOUNT_NOT_ACTIVE, INSUFFICIENT_FUNDS). */
        public volatile String businessCode = "ACCOUNT_NOT_ACTIVE";
        final Map<String, PostingResult> postingsByKey = new ConcurrentHashMap<>();
        final Map<String, PostingResult> postingsByRef = new ConcurrentHashMap<>();
        public final Map<String, PostingRequest> requestsByKey = new ConcurrentHashMap<>();
        public volatile int postingExecutions;

        public void reset() {
            customers.clear();
            accounts.clear();
            behaviors.clear();
            failBehavior = false;
            postingMode = PostingMode.SUCCESS;
            businessCode = "ACCOUNT_NOT_ACTIVE";
            postingsByKey.clear();
            postingsByRef.clear();
            requestsByKey.clear();
            postingExecutions = 0;
        }

        /**
         * {@code synchronized} : le test de concurrence (CA-REP-02) appelle ce
         * faux FinCore depuis 20 fils ; la section critique doit rester atomique
         * (contrôle de doublon + compteur exacts).
         */
        @Override
        public synchronized PostingResult createPosting(PostingRequest request, String idempotencyKey) {
            PostingResult already = postingsByKey.get(idempotencyKey);
            if (already != null) {
                return already; // rejeu idempotent : aucune seconde exécution
            }
            if (postingMode == PostingMode.BUSINESS_409) {
                throw new com.wince.loancore.integration.domain.CoreBankingBusinessException(
                        409, businessCode, "Refus métier FinCore simulé (" + businessCode + ")");
            }
            if (postingMode == PostingMode.UNAVAILABLE) {
                throw new com.wince.loancore.shared.domain.LoanCoreException(
                        com.wince.loancore.shared.domain.ErrorCode.CORE_BANKING_UNAVAILABLE,
                        "FinCore simulé injoignable");
            }
            postingExecutions++;
            BigDecimal amount = request.entries().stream()
                    .filter(e -> "DEBIT".equals(e.direction()))
                    .map(PostingEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            PostingResult result = new PostingResult(UUID.randomUUID(),
                    request.externalReference(), "COMPLETED", amount,
                    request.entries().get(0).currency());
            postingsByKey.put(idempotencyKey, result);
            postingsByRef.put(request.externalReference(), result);
            requestsByKey.put(idempotencyKey, request);
            if (postingMode == PostingMode.TIMEOUT_AFTER_EXECUTE) {
                throw new com.wince.loancore.shared.domain.LoanCoreException(
                        com.wince.loancore.shared.domain.ErrorCode.CORE_BANKING_UNAVAILABLE,
                        "Timeout simulé APRÈS exécution du posting");
            }
            return result;
        }

        @Override
        public Optional<PostingResult> findPostingByExternalReference(String externalReference) {
            return Optional.ofNullable(postingsByRef.get(externalReference));
        }

        /** Altère le montant stocké d'un posting (test de réconciliation). */
        public void tamperPostingAmount(String externalReference, BigDecimal newAmount) {
            PostingResult original = postingsByRef.get(externalReference);
            postingsByRef.put(externalReference, new PostingResult(original.postingId(),
                    original.externalReference(), original.status(), newAmount, original.currency()));
        }

        public void registerCustomer(UUID id, String kycLevel) {
            registerCustomer(id, kycLevel, LocalDate.of(1990, 1, 1));
        }

        public void registerCustomer(UUID id, String kycLevel, LocalDate birthDate) {
            customers.put(id, new CustomerSnapshot(id, birthDate, kycLevel, "VERIFIED", true));
        }

        public void setBehavior(UUID accountId, BehaviorSummary summary) {
            behaviors.put(accountId, summary);
        }

        /** Résumé comportemental « excellent » (solde moyen 6× l'échéance, entrées régulières…). */
        public BehaviorSummary excellentBehavior() {
            return new BehaviorSummary(36, new BigDecimal("600000"), new BigDecimal("6000000"),
                    6, new BigDecimal("0.10"), 0);
        }

        public UUID registerAccount(UUID customerId, String currency, String status) {
            UUID accountId = UUID.randomUUID();
            accounts.put(accountId, new AccountSnapshot(accountId, customerId, currency, status, new BigDecimal("5000000")));
            return accountId;
        }

        @Override
        public Optional<CustomerSnapshot> findCustomer(UUID customerId) {
            return Optional.ofNullable(customers.get(customerId));
        }

        @Override
        public Optional<AccountSnapshot> findAccount(UUID accountId) {
            return Optional.ofNullable(accounts.get(accountId));
        }

        @Override
        public BehaviorSummary behaviorSummary(UUID accountId, int months) {
            if (failBehavior) {
                throw new com.wince.loancore.shared.domain.LoanCoreException(
                        com.wince.loancore.shared.domain.ErrorCode.CORE_BANKING_UNAVAILABLE,
                        "FinCore simulé en panne (test)");
            }
            return behaviors.get(accountId); // null = pas de comportement enregistré → mode dégradé
        }
    }

    public static final FakeGateway GATEWAY = new FakeGateway();

    @Bean
    @Primary
    CoreBankingGateway fakeCoreBankingGateway() {
        return GATEWAY;
    }
}
