package com.wince.loancore.integration.infrastructure;

import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Jeton technique SERVICE pour appeler l'API interne FinCore (RG-AUTH-04).
 * Connexion au démarrage paresseux (premier appel), mise en cache et
 * renouvellement anticipé (5 min avant expiration). Les identifiants
 * viennent des variables d'environnement — jamais en dur.
 */
@Component
public class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);
    private static final Duration SAFETY_MARGIN = Duration.ofMinutes(5);

    private final RestClient restClient;
    private final String email;
    private final String password;
    private final Clock clock;

    private volatile String cachedToken;
    private volatile Instant expiresAt = Instant.EPOCH;

    public ServiceTokenProvider(RestClient finCoreRestClient,
                                @Value("${loancore.core-banking.service-email:loancore-service@fincore.local}") String email,
                                @Value("${loancore.core-banking.service-password:}") String password,
                                Clock clock) {
        this.restClient = finCoreRestClient;
        this.email = email;
        this.password = password;
        this.clock = clock;
    }

    /** Jeton valide (renouvelé si proche de l'expiration). */
    public String currentToken() {
        if (cachedToken != null && clock.instant().isBefore(expiresAt.minus(SAFETY_MARGIN))) {
            return cachedToken;
        }
        synchronized (this) {
            if (cachedToken != null && clock.instant().isBefore(expiresAt.minus(SAFETY_MARGIN))) {
                return cachedToken;
            }
            login();
            return cachedToken;
        }
    }

    /** Invalide le cache (après un 401 : le jeton a pu être révoqué). */
    public synchronized void invalidate() {
        cachedToken = null;
        expiresAt = Instant.EPOCH;
    }

    private void login() {
        try {
            record LoginResponse(String accessToken, long expiresIn) {
            }
            LoginResponse response = restClient.post()
                    .uri("/api/v1/auth/login")
                    .body(Map.of("email", email, "password", password))
                    .retrieve()
                    .body(LoginResponse.class);
            if (response == null || response.accessToken() == null || response.accessToken().isBlank()) {
                throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                        "FinCore n'a pas retourné de jeton technique (login SERVICE).");
            }
            cachedToken = response.accessToken();
            long ttl = response.expiresIn() > 0 ? response.expiresIn() : 900;
            expiresAt = clock.instant().plusSeconds(ttl);
            log.debug("Jeton technique SERVICE obtenu (expire dans {} s)", ttl);
        } catch (RestClientException ex) {
            throw new LoanCoreException(ErrorCode.CORE_BANKING_UNAVAILABLE,
                    "Connexion technique à FinCore impossible (login SERVICE).");
        }
    }
}
