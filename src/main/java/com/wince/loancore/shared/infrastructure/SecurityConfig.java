package com.wince.loancore.shared.infrastructure;

import com.wince.loancore.shared.domain.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Chaîne de sécurité de LoanCore : stateless, resource server JWT validant les
 * jetons <strong>FinCore</strong> (RG-AUTH-01/02).
 *
 * <p><strong>Refuser par défaut</strong> : seuls {@code /actuator/health*} et
 * le contrat OpenAPI (dev) sont publics ; tout le reste exige un jeton valide.
 * Les autorisations fines (matrice des droits) sont posées par
 * {@code @PreAuthorize} sur les contrôleurs ({@code @EnableMethodSecurity}).</p>
 *
 * <p>401 (sans/mauvais jeton) et 403 (jeton valide, droits insuffisants)
 * renvoient le même corps {@code application/problem+json} que
 * {@code GlobalExceptionHandler}, avec le {@code traceId} du MDC.</p>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Santé Docker + monitoring (toujours public).
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/**",
                                "/actuator/info")
                        .permitAll()
                        // Contrat OpenAPI + Swagger UI (public en dev ;
                        // désactivés en prod via springdoc.* = false).
                        .requestMatchers(
                                "/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html")
                        .permitAll()
                        // Tout le reste exige un jeton FinCore valide.
                        .anyRequest().authenticated())
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(unauthenticatedEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler()))
                // Resource server JWT. Piège Spring Security 7 : déclarer
                // explicitement le format `jwt(...)`, sinon le build échoue
                // (« Jwt and Opaque Token are the only supported formats »).
                .oauth2ResourceServer(oauth2 -> oauth2
                        .authenticationEntryPoint(unauthenticatedEntryPoint())
                        .accessDeniedHandler(accessDeniedHandler())
                        .jwt(Customizer.withDefaults()));
        return http.build();
    }

    /** 401 UNAUTHENTICATED — corps problem+json, traceId inclus. */
    private static AuthenticationEntryPoint unauthenticatedEntryPoint() {
        return (HttpServletRequest request, HttpServletResponse response,
                org.springframework.security.core.AuthenticationException authException)
                -> writeProblem(response, HttpServletResponse.SC_UNAUTHORIZED,
                        ErrorCode.UNAUTHENTICATED,
                        "Authentification requise : jeton absent, expiré ou invalide.",
                        request);
    }

    /** 403 ACCESS_DENIED — jeton présent mais droits insuffisants. */
    private static AccessDeniedHandler accessDeniedHandler() {
        return (HttpServletRequest request, HttpServletResponse response,
                org.springframework.security.access.AccessDeniedException accessDeniedException)
                -> writeProblem(response, HttpServletResponse.SC_FORBIDDEN,
                        ErrorCode.ACCESS_DENIED,
                        "Vous n'avez pas les droits nécessaires pour cette ressource.",
                        request);
    }

    /**
     * Écrit un corps {@code application/problem+json} minimal — dupliqué
     * volontairement car Security s'exécute <em>avant</em> les contrôleurs : le
     * {@code @RestControllerAdvice} n'est jamais atteint sur ce chemin.
     */
    private static void writeProblem(HttpServletResponse response, int status,
                                     ErrorCode code, String detail,
                                     HttpServletRequest request)
            throws IOException {
        String traceId = MDC.get(CorrelationIdFilter.MDC_KEY);
        String body = "{\"type\":\"" + code.type()
                + "\",\"title\":\"" + code.title()
                + "\",\"status\":" + status
                + ",\"detail\":\"" + detail
                + "\",\"instance\":\"" + request.getRequestURI()
                + "\",\"code\":\"" + code.name()
                + "\",\"traceId\":\"" + (traceId != null ? traceId : "unknown")
                + "\"}";
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(body);
    }
}
