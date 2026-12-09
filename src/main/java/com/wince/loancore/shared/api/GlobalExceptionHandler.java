package com.wince.loancore.shared.api;

import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.shared.infrastructure.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Traducteur unique des exceptions en corps d'erreur <strong>RFC 9457</strong>
 * ({@code application/problem+json}) — §10 du cahier des charges.
 *
 * <p>Quel que soit le chemin qui échoue, le client reçoit le même format :
 * {@code type/title/status/detail/instance}, plus {@code code} (stable),
 * {@code traceId} (identique aux logs via le MDC) et {@code timestamp}
 * (injecté par {@link Clock}, donc testable). Jamais de stack trace côté client.</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final Clock clock;

    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    /** Toute exception métier explicite → son statut et son code. */
    @ExceptionHandler(LoanCoreException.class)
    public ProblemDetail onLoanCore(LoanCoreException ex, HttpServletRequest request) {
        log.warn("Règle métier refusée : code={} detail={}", ex.errorCode().name(), ex.getMessage());
        ProblemDetail problem = problem(ex.errorCode(), ex.getMessage(), request);
        ex.details().forEach(problem::setProperty);
        return problem;
    }

    /**
     * Erreurs de validation Bean Validation → 400 avec la liste champ → message,
     * pour que le client sache exactement quoi corriger.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail onValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        Map<String, String> fields = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(fe ->
                fields.putIfAbsent(fe.getField(),
                        fe.getDefaultMessage() != null ? fe.getDefaultMessage() : "valeur invalide"));
        log.debug("Validation échouée sur {} champ(s) : {}", fields.size(), fields.keySet());

        ProblemDetail problem = problem(ErrorCode.VALIDATION_FAILED,
                "Le corps de la requête contient " + fields.size() + " erreur(s) de validation.", request);
        problem.setProperty("errors", fields);
        return problem;
    }

    /** Type de paramètre incorrect (ex. {@code ?page=abc}) → 400. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail onTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String detail = "Le paramètre '" + ex.getName() + "' a une valeur invalide : '"
                + ex.getValue() + "'.";
        log.debug(detail);
        return problem(ErrorCode.VALIDATION_FAILED, detail, request);
    }

    /** Corps JSON malformé ou illisible → 400. */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ProblemDetail onUnreadable(
            org.springframework.http.converter.HttpMessageNotReadableException ex,
            HttpServletRequest request) {
        log.debug("Corps illisible : {}", ex.getMessage());
        return problem(ErrorCode.VALIDATION_FAILED,
                "Le corps de la requête est illisible ou ne correspond pas au format attendu.", request);
    }

    /**
     * Chemin inexistant → 404. Volontairement la même réponse qu'une ressource
     * interdite : on ne révèle jamais l'existence d'une ressource (un client qui
     * tente de lire le prêt d'un autre reçoit 404, pas 403).
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail onNotFound(NoResourceFoundException ex, HttpServletRequest request) {
        log.debug("Ressource introuvable : {}", ex.getResourcePath());
        return problem(ErrorCode.RESOURCE_NOT_FOUND, "La ressource demandée n'existe pas.", request);
    }

    /**
     * {@link AccessDeniedException} levée DANS un contrôleur ({@code @PreAuthorize}
     * sur méthode) : interceptée par le {@code DispatcherServlet}, elle
     * n'atteint jamais l'{@code ExceptionTranslationFilter}. Sans ce handler,
     * elle tomberait sur le catch-all → 500 au lieu du 403 attendu.
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail onAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        log.warn("Accès refusé : {}", ex.getMessage());
        return problem(ErrorCode.ACCESS_DENIED,
                "Vous n'avez pas les droits nécessaires pour cette ressource.", request);
    }

    /**
     * Filet de sécurité : 500 {@code INTERNAL_ERROR}, détail générique, stack
     * trace loguée côté serveur uniquement (jamais de fuite d'information).
     */
    @ExceptionHandler(Exception.class)
    public ProblemDetail onUnexpected(Exception ex, HttpServletRequest request) {
        log.error("Erreur interne non gérée : {}", ex.getMessage(), ex);
        return problem(ErrorCode.INTERNAL_ERROR,
                "Une erreur interne est survenue. Contactez l'assistance avec le traceId.", request);
    }

    private ProblemDetail problem(ErrorCode code, String detail, HttpServletRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.valueOf(code.httpStatus()), detail);
        problem.setType(URI.create(code.type()));
        problem.setTitle(code.title());
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code.name());
        String traceId = MDC.get(CorrelationIdFilter.MDC_KEY);
        problem.setProperty("traceId", traceId != null ? traceId : "unknown");
        problem.setProperty("timestamp", clock.instant().toString());
        return problem;
    }
}
