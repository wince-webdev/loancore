package com.wince.loancore.integration.infrastructure;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Client HTTP vers FinCore (RG-INT-01) : timeouts de connexion 2 s et
 * de lecture 5 s. Jamais appelé à l'intérieur d'une transaction JPA
 * ouverte (RG-INT-04) — les services orchestrent hors transaction.
 */
@Configuration
public class FinCoreRestClientConfig {

    @Bean
    public RestClient finCoreRestClient(
            @Value("${loancore.core-banking.base-url:http://localhost:8080}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }
}
