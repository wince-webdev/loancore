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

        void reset() {
            customers.clear();
            accounts.clear();
        }

        void registerCustomer(UUID id, String kycLevel) {
            customers.put(id, new CustomerSnapshot(id, LocalDate.of(1990, 1, 1), kycLevel, "VERIFIED", true));
        }

        UUID registerAccount(UUID customerId, String currency, String status) {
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
    }

    static final FakeGateway GATEWAY = new FakeGateway();

    @Bean
    @Primary
    CoreBankingGateway fakeCoreBankingGateway() {
        return GATEWAY;
    }
}
