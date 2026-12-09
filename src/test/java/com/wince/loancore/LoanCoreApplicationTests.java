package com.wince.loancore;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Test de fumée : le contexte Spring démarre avec la vraie base PostgreSQL
 * (Testcontainers) et Flyway applique la migration V1 sans erreur
 * ({@code ddl-auto: validate} garantit l'absence de dérive de schéma).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class LoanCoreApplicationTests {

    @Test
    void contextLoads() {
        // Si ce test passe, le socle technique L1 est branché.
    }
}
