package com.wince.loancore.shared.infrastructure;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Personnalisation du document OpenAPI servi dans Swagger UI.
 *
 * <p>Le document est <strong>la référence du contrat</strong> : titre, version,
 * contact et schéma de sécurité JWT ({@code bearerAuth}) utilisé par le bouton
 * <em>Authorize</em> de Swagger UI.</p>
 */
@Configuration
public class OpenApiConfig {

    public static final String BEARER_SCHEME = "bearerAuth";

    @Bean
    public OpenAPI loanCoreOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("LoanCore API")
                        .version("1.0.0")
                        .description("""
                                Moteur de crédit LoanCore (UEMOA) — service intégré à FinCore.

                                Simulation, scoring explicable, octroi, décaissement,
                                remboursement, recouvrement et pilotage du risque.
                                Tous les codes d'erreur métier sont documentés dans
                                `ErrorCode` et renvoyés au format RFC 9457
                                (`application/problem+json`) avec le champ `code`.
                                """)
                        .contact(new Contact()
                                .name("Équipe LoanCore")
                                .email("dev@loancore.example"))
                        .license(new License()
                                .name("Propriétaire")
                                .url("https://loancore.example/licence")))
                .components(new Components()
                        .addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("JWT d'accès FinCore (POST /api/v1/auth/login)")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }
}
