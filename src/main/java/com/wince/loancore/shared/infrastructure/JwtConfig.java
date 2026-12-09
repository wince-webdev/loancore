package com.wince.loancore.shared.infrastructure;

import java.nio.charset.StandardCharsets;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/**
 * Beans du <em>resource server</em> JWT pour LoanCore.
 *
 * <p><strong>LoanCore ne fait que VALIDER</strong> les jetons émis par FinCore
 * (RG-AUTH-01) : il n'émet jamais de jeton, ne gère aucun mot de passe. Il
 * partage donc uniquement le secret HS256 de FinCore (variable
 * {@code FINCORE_JWT_SECRET}) pour vérifier la signature et l'expiration.</p>
 *
 * <p>Le bean {@link JwtDecoder} est construit à partir de la même clé que le
 * signataire FinCore : une clé différente = tous les jetons rejetés (401).</p>
 */
@Configuration
public class JwtConfig {

    @Bean
    public JwtDecoder jwtDecoder(@Value("${loancore.security.jwt-secret}") String secret) {
        // HS256 exige ≥ 256 bits (32 octets) : échec net au démarrage plutôt
        // qu'une vérification silencieusement faible.
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        if (keyBytes.length < 32) {
            throw new IllegalStateException(
                    "loancore.security.jwt-secret (FINCORE_JWT_SECRET) doit faire au moins 256 bits (32 octets).");
        }
        SecretKeySpec key = new SecretKeySpec(keyBytes, "HmacSHA256");
        return NimbusJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    /**
     * Traduit le claim {@code role} du JWT FinCore en autorité Spring
     * {@code ROLE_LOAN_OFFICER}… — c'est ce qui rend possibles les
     * {@code hasRole("CREDIT_MANAGER")} de la matrice des droits (§6).
     */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("role"); // claim émis par FinCore
        authorities.setAuthorityPrefix("ROLE_");     // → ROLE_*, compatible hasRole(...)
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }
}
