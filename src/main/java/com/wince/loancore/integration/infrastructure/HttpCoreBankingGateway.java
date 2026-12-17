package com.wince.loancore.integration.infrastructure;

import com.wince.loancore.integration.domain.CoreBankingGateway;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.shared.infrastructure.CorrelationIdFilter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Adaptateur HTTP du port {@link CoreBankingGateway} vers l'API interne
 * FinCore (phase L0) : `GET /internal/customers/{id}` et
 * `GET /internal/accounts/{id}`, rôle SERVICE, `X-Correlation-Id` propagé
 * (RG-INT-07). Un 404 métier → `Optional.empty()` ; une panne technique
 * → `CORE_BANKING_UNAVAILABLE` (503). Retry/circuit-breaker : L5.
 */
@Component
public class HttpCoreBankingGateway implements CoreBankingGateway {

    private final RestClient restClient;
    private final ServiceTokenProvider tokenProvider;

    public HttpCoreBankingGateway(RestClient finCoreRestClient, ServiceTokenProvider tokenProvider) {
        this.restClient = finCoreRestClient;
        this.tokenProvider = tokenProvider;
    }

    private record CustomerJson(UUID id, LocalDate birthDate, String kycLevel, String kycStatus, boolean adult) {
    }

    private record AccountJson(UUID id, UUID customerId, String currency, String status, BigDecimal balance) {
    }

    @Override
    public Optional<CustomerSnapshot> findCustomer(UUID customerId) {
        CustomerJson json = get("/api/v1/internal/customers/{id}", customerId, CustomerJson.class);
        if (json == null) {
            return Optional.empty();
        }
        return Optional.of(new CustomerSnapshot(json.id(), json.birthDate(), json.kycLevel(),
                json.kycStatus(), json.adult()));
    }

    @Override
    public Optional<AccountSnapshot> findAccount(UUID accountId) {
        AccountJson json = get("/api/v1/internal/accounts/{id}", accountId, AccountJson.class);
        if (json == null) {
            return Optional.empty();
        }
        return Optional.of(new AccountSnapshot(json.id(), json.customerId(), json.currency(),
                json.status(), json.balance()));
    }

    private <T> T get(String uri, UUID id, Class<T> type) {
        try {
            return restClient.get()
                    .uri(uri, id)
                    .header("Authorization", "Bearer " + tokenProvider.currentToken())
                    .header("X-Correlation-Id", correlationId())
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (req, res) -> {
                        if (res.getStatusCode().value() == 404) {
                            // 404 métier : ressource inconnue côté FinCore → Optional.empty()
                            throw new NotFoundSignal();
                        }
                        if (res.getStatusCode().value() == 401 || res.getStatusCode().value() == 403) {
                            tokenProvider.invalidate();
                        }
                        throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                                "FinCore a refusé l'appel interne (HTTP " + res.getStatusCode().value() + ").");
                    })
                    .body(type);
        } catch (NotFoundSignal signal) {
            return null;
        } catch (LoanCoreException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                    "FinCore est injoignable pour la lecture inter-système.");
        }
    }

    @Override
    public BehaviorSummary behaviorSummary(UUID accountId, int months) {
        record BehaviorJson(UUID accountId, int months, long accountAgeMonths,
                            BigDecimal averageDailyBalance, BigDecimal totalCredits,
                            int monthsWithRecurringCredit, BigDecimal creditsRegularity,
                            long insufficientFundsRefusals) {
        }
        BehaviorJson json = get("/api/v1/internal/accounts/{id}/behavior-summary?months=" + months,
                accountId, BehaviorJson.class);
        if (json == null) {
            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                    "Résumé comportemental introuvable côté FinCore pour le compte " + accountId);
        }
        return new BehaviorSummary(json.accountAgeMonths(), json.averageDailyBalance(),
                json.totalCredits(), json.monthsWithRecurringCredit(), json.creditsRegularity(),
                json.insufficientFundsRefusals());
    }

    private String correlationId() {
        String id = MDC.get(CorrelationIdFilter.MDC_KEY);
        return id != null ? id : "unknown";
    }

    /** Signal interne (flux) pour transformer un 404 en Optional.empty(). */
    private static final class NotFoundSignal extends RuntimeException {
        @Override
        public synchronized Throwable fillInStackTrace() {
            return this; // pas de stack pour un flux de contrôle
        }
    }
}
