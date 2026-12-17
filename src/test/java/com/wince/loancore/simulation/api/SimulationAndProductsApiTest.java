package com.wince.loancore.simulation.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.wince.loancore.TestcontainersConfiguration;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import tools.jackson.databind.ObjectMapper;

/**
 * Tests d'intégration L2 (Testcontainers + Flyway V3) :
 * seed des produits, simulation par produit, bornes CA-PRD-01,
 * plafond d'usure RG-SIM-07 et matrice ADMIN (§6).
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class SimulationAndProductsApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private String token(String role) {
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("fincore").subject(UUID.randomUUID().toString())
                .issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("role", role).build();
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private String bearer(String role) {
        return "Bearer " + token(role);
    }

    private long productIdOf(String productsJson, String code) throws Exception {
        for (var p : objectMapper.readTree(productsJson)) {
            if (code.equals(p.get("code").asString())) {
                return p.get("id").longValue();
            }
        }
        throw new IllegalStateException("Produit absent du catalogue : " + code);
    }

    /** Le seed V3 expose les 4 produits de l'annexe A. */
    @Test
    void seededProductsAreListed() throws Exception {
        mockMvc.perform(get("/api/v1/products").header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[?(@.code=='PERSO-STD')].annualNominalRate").value(0.12));
    }

    /** Simulation par produit : taux/frais du produit appliqués, échéancier complet. */
    @Test
    void simulateByProductAppliesNominalRateAndFees() throws Exception {
        // Récupère l'id de PERSO-STD via le catalogue.
        String body = mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long persoId = productIdOf(body, "PERSO-STD");

        mockMvc.perform(post("/api/v1/simulations")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productId": %d, "principal": 1000000, "termMonths": 12,
                                 "firstDueDate": "2026-02-01"}""".formatted(persoId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedule.length()").value(12))
                .andExpect(jsonPath("$.originationFee").value(10000))
                .andExpect(jsonPath("$.teg").value(org.hamcrest.Matchers.greaterThan(0.12)))
                .andExpect(jsonPath("$.schedule[11].capitalRemainingEnd").value(0));
    }

    /** CA-PRD-01 : montant et durée hors bornes du produit → 400 structurés. */
    @Test
    void simulateByProductRejectsOutOfRangeAmountAndTerm() throws Exception {
        String body = mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long persoId = productIdOf(body, "PERSO-STD");

        mockMvc.perform(post("/api/v1/simulations")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\": %d, \"principal\": 100, \"termMonths\": 12}".formatted(persoId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AMOUNT_OUT_OF_RANGE"));

        mockMvc.perform(post("/api/v1/simulations")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\": %d, \"principal\": 1000000, \"termMonths\": 3}".formatted(persoId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TERM_OUT_OF_RANGE"));
    }

    /** RG-SIM-07 : un taux de 40 % dépasse le plafond démo (0.30) → 422. */
    @Test
    void usuryCapRejectsExcessiveTeg() throws Exception {
        mockMvc.perform(post("/api/v1/simulations")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"principal": 100000, "annualNominalRate": 0.40, "termMonths": 12,
                                 "amortizationType": "ANNUITY", "currency": "XOF",
                                 "firstDueDate": "2026-02-01"}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("USURY_CAP_EXCEEDED"));
    }

    /** Comparaison : 3 scénarios OK, 4 → 400 VALIDATION_FAILED (RG-SIM-09). */
    @Test
    void compareAcceptsUpToThreeScenarios() throws Exception {
        String one = """
                {"principal": 500000, "annualNominalRate": 0.12, "termMonths": 12,
                 "amortizationType": "ANNUITY", "currency": "XOF", "firstDueDate": "2026-02-01"}""";
        mockMvc.perform(post("/api/v1/simulations/compare")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[" + one + "," + one + "," + one + "]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        mockMvc.perform(post("/api/v1/simulations/compare")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[" + one + "," + one + "," + one + "," + one + "]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    /** RG-PRD-01/§6 : seul ADMIN crée un produit ; un CUSTOMER reçoit 403. */
    @Test
    void onlyAdminCanCreateProducts() throws Exception {
        String payload = """
                {"code": "TEST-ADMIN", "name": "Produit de test", "type": "PERSONAL",
                 "currency": "XOF", "minAmount": 10000, "maxAmount": 1000000,
                 "minTermMonths": 3, "maxTermMonths": 24, "annualNominalRate": 0.10,
                 "amortizationType": "ANNUITY", "originationFeePercent": 0.01,
                 "insuranceAnnualPercent": 0, "gracePeriodMonths": 0,
                 "minKycLevel": "LEVEL_2", "penaltyGraceDays": 3}""";

        mockMvc.perform(post("/api/v1/admin/products")
                        .header(HttpHeaders.AUTHORIZATION, bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/v1/admin/products")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("TEST-ADMIN"));
    }
}
