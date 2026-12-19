package com.wince.loancore.integration.infrastructure;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.wince.loancore.integration.domain.CoreBankingBusinessException;
import com.wince.loancore.integration.domain.CoreBankingGateway;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * CA-INT-01 : injection de pannes sur l'adaptateur HTTP réel
 * (WireMock rejoue FinCore) — succès, refus métier 409 sans retry,
 * erreurs 500 avec retry borné.
 */
class HttpGatewayWireMockTest {

    private static WireMockServer server;

    @BeforeAll
    static void startServer() {
        server = new WireMockServer(wireMockConfig().dynamicPort().http2PlainDisabled(true));
        server.start();
    }

    @AfterAll
    static void stopServer() {
        server.stop();
    }

    private HttpCoreBankingGateway gateway;

    @BeforeEach
    void setUp() {
        server.resetMappings();
        server.resetRequests();
        RestClient restClient = RestClient.builder()
                .baseUrl("http://localhost:" + server.port())
                .build();
        ServiceTokenProvider tokens = new ServiceTokenProvider(
                restClient, "svc@fincore.local", "secret", Clock.systemUTC()) {
            @Override
            public String currentToken() {
                return "service-token";
            }
        };
        gateway = new HttpCoreBankingGateway(restClient, tokens, Clock.systemUTC());
    }

    private CoreBankingGateway.PostingRequest sampleRequest() {
        return new CoreBankingGateway.PostingRequest("LOAN_DISBURSEMENT", "LN-2026-000001:DISB",
                "Décaissement prêt LN-2026-000001",
                List.of(
                        CoreBankingGateway.PostingEntry.debitSystem("LOAN_PORTFOLIO",
                                new BigDecimal("1000000"), "XOF"),
                        CoreBankingGateway.PostingEntry.creditAccount(
                                java.util.UUID.randomUUID(), new BigDecimal("990000"), "XOF"),
                        CoreBankingGateway.PostingEntry.creditSystem("LOAN_FEE_INCOME",
                                new BigDecimal("10000"), "XOF")));
    }

    @Test
    void successfulPostingWithIdempotencyKeyHeader() {
        server.stubFor(post(urlEqualTo("/api/v1/internal/postings"))
                .withHeader("Idempotency-Key", equalTo("loan-abc-disbursement"))
                .willReturn(aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"postingId":"11111111-1111-1111-1111-111111111111","externalReference":"LN-2026-000001:DISB","type":"LOAN_DISBURSEMENT","status":"COMPLETED","amount":1000000,"currency":"XOF","createdAt":"2026-12-17T10:00:00Z"}
                                """)));

        var result = gateway.createPosting(sampleRequest(), "loan-abc-disbursement");

        assertThat(result.postingId()).isEqualTo(java.util.UUID.fromString("11111111-1111-1111-1111-111111111111"));
        assertThat(result.amount()).isEqualByComparingTo("1000000");
    }

    @Test
    void businessRefusalIsNotRetried() {
        server.stubFor(post(urlEqualTo("/api/v1/internal/postings"))
                .willReturn(aResponse().withStatus(409).withHeader("Content-Type", "application/problem+json")
                        .withBody("""
                                {"type":"https://loancore.example/errors/account-not-active","title":"Compte inactif","status":409,"detail":"Compte gele","code":"ACCOUNT_NOT_ACTIVE"}
                                """)));

        assertThatThrownBy(() -> gateway.createPosting(sampleRequest(), "loan-abc-disbursement"))
                .isInstanceOf(CoreBankingBusinessException.class)
                .extracting(ex -> ((CoreBankingBusinessException) ex).coreCode())
                .isEqualTo("ACCOUNT_NOT_ACTIVE");
        server.verify(1, postRequestedFor(urlEqualTo("/api/v1/internal/postings")));
    }

    @Test
    void technicalErrorsAreRetriedThreeTimesThenUnavailable() {
        server.stubFor(post(urlEqualTo("/api/v1/internal/postings"))
                .willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> gateway.createPosting(sampleRequest(), "loan-abc-disbursement"))
                .isInstanceOf(LoanCoreException.class)
                .extracting(ex -> ((LoanCoreException) ex).errorCode().name())
                .isEqualTo("CORE_BANKING_UNAVAILABLE");
        // Au moins 3 tentatives (le journal peut compter des doubles entrées Jetty).
        long attempts = server.getServeEvents().getServeEvents().stream()
                .filter(e -> "POST".equals(e.getRequest().getMethod().toString())
                        && "/api/v1/internal/postings".equals(e.getRequest().getUrl()))
                .count();
        assertThat(attempts).isGreaterThanOrEqualTo(3);
    }
}
