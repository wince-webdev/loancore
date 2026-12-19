package com.wince.loancore.shared.api;

import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Identité de l'appelant extraite du jeton FinCore (RG-AUTH-01) : sujet =
 * identifiant utilisateur, premier rôle {@code ROLE_*} = rôle métier.
 * Centralisé pour que tous les contrôleurs lisent le jeton de la même façon.
 */
public record Actor(UUID id, String role) {

    public static Actor from(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof Jwt jwt)) {
            throw new LoanCoreException(ErrorCode.UNAUTHENTICATED, "Jeton FinCore requis.");
        }
        String role = auth.getAuthorities().stream()
                .map(a -> a.getAuthority())
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring("ROLE_".length()))
                .sorted()
                .findFirst().orElse("CUSTOMER");
        return new Actor(UUID.fromString(jwt.getSubject()), role);
    }
}
