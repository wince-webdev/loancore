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

        public void reset() {
            customers.clear();
            accounts.clear();
            behaviors.clear();
            failBehavior = false;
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
