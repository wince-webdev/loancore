package com.wince.loancore;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base PostgreSQL 17 jetable pour les tests d'intégration (même démarche que
 * FinCore). Testcontainers démarre un vrai PostgreSQL : on teste donc le vrai
 * comportement SQL (types, contraintes, {@code FOR UPDATE}, {@code jsonb}) —
 * pas une approximation H2.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        // PostgreSQL 17 imposé par le cahier des charges (§4) — jamais `latest`.
        return new PostgreSQLContainer(DockerImageName.parse("postgres:17"));
    }
}
