package com.wince.loancore.integration.infrastructure;

import com.wince.loancore.integration.domain.CoreBankingBusinessException;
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
    private final CircuitBreaker circuitBreaker;

    public HttpCoreBankingGateway(RestClient finCoreRestClient, ServiceTokenProvider tokenProvider,
                                  java.time.Clock clock) {
        this.restClient = finCoreRestClient;
        this.tokenProvider = tokenProvider;
        this.circuitBreaker = new CircuitBreaker(5, java.time.Duration.ofSeconds(30), clock);
    }

    /** Accès au disjoncteur (tests/métriques). */
    CircuitBreaker circuitBreaker() {
        return circuitBreaker;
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

    // ── Postings avec retry + circuit breaker (L5, RG-INT-02/03) ───────

    private record PostingJson(UUID postingId, String externalReference, String status,
                               BigDecimal amount, String currency) {
    }

    @Override
    public PostingResult createPosting(PostingRequest request, String idempotencyKey) {
        // Retry uniquement sur erreurs techniques, uniquement pour cet appel
        // idempotent (même clé déterministe : le rejeu ne peut pas doubler).
        long backoffMs = 100;
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (!circuitBreaker.allowRequest()) {
                throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                        "Circuit FinCore ouvert : opération replanifiée via la reprise.");
            }
            try {
                PostingJson json = postOnce(request, idempotencyKey);
                circuitBreaker.recordSuccess();
                return new PostingResult(json.postingId(), json.externalReference(), json.status(),
                        json.amount(), json.currency());
            } catch (CoreBankingBusinessException business) {
                circuitBreaker.recordSuccess(); // FinCore a répondu : il est joignable
                throw business;
            } catch (LoanCoreException unavailable) {
                circuitBreaker.recordFailure();
                if (attempt == 3) {
                    throw unavailable;
                }
                sleep(backoffMs);
                backoffMs *= 2;
            }
        }
        throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE, "FinCore injoignable.");
    }

    private PostingJson postOnce(PostingRequest request, String idempotencyKey) {
        var entries = request.entries().stream().map(entry -> {
            var account = entry.systemCode() != null
                    ? java.util.Map.of("systemCode", entry.systemCode())
                    : java.util.Map.of("id", entry.accountId());
            return java.util.Map.of("account", account, "direction", entry.direction(),
                    "amount", entry.amount(), "currency", entry.currency());
        }).toList();
        var body = java.util.Map.of("type", request.type(),
                "externalReference", request.externalReference(),
                "description", request.description(), "entries", entries);
        try {
            return restClient.post()
                    .uri("/api/v1/internal/postings")
                    .header("Authorization", "Bearer " + tokenProvider.currentToken())
                    .header("Idempotency-Key", idempotencyKey)
                    .header("X-Correlation-Id", correlationId())
                    .body(body)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        int status = res.getStatusCode().value();
                        String responseBody = new String(res.getBody().readAllBytes(),
                                java.nio.charset.StandardCharsets.UTF_8);
                        if (status == 401 || status == 403) {
                            tokenProvider.invalidate();
                            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                                    "Jeton SERVICE refuse par FinCore (HTTP " + status + ").");
                        }
                        if (status >= 400 && status < 500) {
                            var matcher = java.util.regex.Pattern
                                    .compile("\"code\"\\s*:\\s*\"([^\"]+)\"").matcher(responseBody);
                            String code = matcher.find() ? matcher.group(1) : "CORE_BANKING_BINARY_REFUSAL";
                            throw new CoreBankingBusinessException(status, code,
                                    "FinCore a refuse le posting (HTTP " + status + ", " + code + ").");
                        }
                        throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                                "FinCore en erreur technique (HTTP " + status + ").");
                    })
                    .body(PostingJson.class);
        } catch (CoreBankingBusinessException | LoanCoreException ex) {
            throw ex;
        } catch (RestClientException ex) {
            // Timeout / connexion : issue inconnue côté FinCore, rejeu sûr via la même clé.
            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                    "Appel posting FinCore interrompu (issue inconnue, rejeu idempotent possible).");
        }
    }

    @Override
    public Optional<PostingResult> findPostingByExternalReference(String externalReference) {
        record LookupJson(UUID postingId, String externalReference, String status,
                          BigDecimal amount, String currency) {
        }
        LookupJson json;
        try {
            json = restClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/api/v1/internal/postings")
                            .queryParam("externalReference", externalReference).build())
                    .header("Authorization", "Bearer " + tokenProvider.currentToken())
                    .header("X-Correlation-Id", correlationId())
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (req, res) -> {
                        if (res.getStatusCode().value() == 404) {
                            throw new NotFoundSignal();
                        }
                        throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                                "Recherche de posting impossible (HTTP " + res.getStatusCode().value() + ").");
                    })
                    .body(LookupJson.class);
        } catch (NotFoundSignal signal) {
            return Optional.empty();
        } catch (LoanCoreException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                    "FinCore injoignable pour la recherche de posting.");
        }
        if (json == null) {
            return Optional.empty();
        }
        return Optional.of(new PostingResult(json.postingId(), json.externalReference(), json.status(),
                json.amount(), json.currency()));
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE, "Interrompu.");
        }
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
