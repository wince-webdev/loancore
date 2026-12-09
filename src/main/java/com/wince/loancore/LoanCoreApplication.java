package com.wince.loancore;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Point d'entrée du service LoanCore (moteur de crédit).
 *
 * <p>Équivalent Symfony : {@code public/index.php} qui démarre le noyau.</p>
 *
 * <ul>
 *   <li>{@code @EnableScheduling} — batchs quotidiens (retards, pénalités,
 *       réconciliation) à partir des phases L5/L6 ;</li>
 *   <li>{@code @EnableAsync} — outbox et notifications asynchrones.</li>
 * </ul>
 */
@SpringBootApplication
@EnableScheduling
@EnableAsync
public class LoanCoreApplication {

    public static void main(String[] args) {
        SpringApplication.run(LoanCoreApplication.class, args);
    }
}
