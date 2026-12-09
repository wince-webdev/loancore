package com.wince.loancore.shared.infrastructure;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Source unique d'horloge du domaine.
 *
 * <p>Toute règle métier dépendant du temps (DPD, pénalités, échéances) doit
 * être <em>reproductible</em> en test : on injecte un {@code Clock} figé plutôt
 * que d'utiliser {@code Instant.now()} en dur.</p>
 *
 * <p>Le « jour bancaire » est défini en {@code Africa/Porto-Novo} (UTC+1, fuseau
 * du siège BCEAO). Le stockage reste en {@code Instant}/UTC — seul le calcul du
 * « jour courant » se fait dans ce fuseau.</p>
 */
@Configuration
public class ClockConfig {

    /** Fuseau du jour bancaire UEMOA (UTC+1, sans heure d'été). */
    public static final ZoneId BANKING_ZONE = ZoneId.of("Africa/Porto-Novo");

    @Bean
    public Clock clock() {
        return Clock.system(BANKING_ZONE);
    }
}
