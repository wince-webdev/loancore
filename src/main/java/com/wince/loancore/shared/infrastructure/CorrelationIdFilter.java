package com.wince.loancore.shared.infrastructure;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Filtre transverse de corrélation : chaque requête possède un identifiant
 * unique présent dans la réponse, les logs et les erreurs (§11 du cahier).
 *
 * <ul>
 *   <li>lit {@code X-Correlation-Id} ; s'il manque, en génère un ;</li>
 *   <li>le place dans le MDC SLF4J (tous les logs de la requête le portent) ;</li>
 *   <li>le renvoie dans l'en-tête de réponse ;</li>
 *   <li>nettoie le MDC en {@code finally} (pas de fuite entre requêtes d'un
 *       même thread de pool).</li>
 * </ul>
 *
 * <p>Le même en-tête est propagé vers FinCore (RG-INT-07).</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdFilter extends OncePerRequestFilter {

    /** Clé MDC partagée entre ce filtre et le handler d'erreurs. */
    public static final String MDC_KEY = "correlationId";

    /** En-tête HTTP utilisé à l'entrée et à la sortie. */
    public static final String HEADER = "X-Correlation-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String correlationId = (incoming == null || incoming.isBlank())
                ? UUID.randomUUID().toString()
                : incoming.trim();

        MDC.put(MDC_KEY, correlationId);
        response.setHeader(HEADER, correlationId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }
}
