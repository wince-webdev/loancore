package com.wince.loancore.scoring.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.application.api.FakeCoreBankingGatewayConfig;
import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.infrastructure.LoanApplicationRepository;
import com.wince.loancore.scoring.domain.ScorecardVersion;
import com.wince.loancore.scoring.infrastructure.ScorecardVersionRepository;
import com.wince.loancore.scoring.infrastructure.ScoringResultRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * Scoring L4 via l'API : auto-approbation, mode dégradé (RG-SCO-08),
 * knock-out âge, rescore immuable (RG-SCO-07) et activation de grille
 * sans modification des anciens résultats (CA-SCO-03).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class ScoringApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LoanApplicationRepository applications;

    @Autowired
    private ScoringResultRepository results;

    @Autowired
    private ScorecardVersionRepository scorecards;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private final FakeCoreBankingGatewayConfig.FakeGateway gateway = FakeCoreBankingGatewayConfig.GATEWAY;

    @BeforeEach
    void resetGateway() {
        gateway.reset();
    }

    private String bearer(UUID subject, String role) {
        SecretKeySpec key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("fincore").subject(subject.toString())
                .issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("role", role).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }

    private record Customer(UUID id, UUID disbursementId, UUID repaymentId) {
    }

    private Customer customer(String kyc, LocalDate birth) {
        UUID id = UUID.randomUUID();
        gateway.registerCustomer(id, kyc, birth);
        UUID disb = gateway.registerAccount(id, "XOF", "ACTIVE");
        UUID repay = gateway.registerAccount(id, "XOF", "ACTIVE");
        gateway.setBehavior(disb, gateway.excellentBehavior());
        return new Customer(id, disb, repay);
    }

    private long productId(String code) throws Exception {
        String body = mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for (var p : objectMapper.readTree(body)) {
            if (code.equals(p.get("code").asString())) {
                return p.get("id").longValue();
            }
        }
        throw new IllegalStateException("Produit absent : " + code);
    }

    private String submitProfile(Customer c, long amount) throws Exception {
        String created = mockMvc.perform(post("/api/v1/applications")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productId": %d, "requestedAmount": %d, "requestedTermMonths": 12,
                                 "disbursementAccountId": "%s", "repaymentAccountId": "%s",
                                 "monthlyNetIncome": 2000000, "otherMonthlyObligations": 0,
                                 "employmentType": "CDI", "employerName": "ACME", "seniorityMonths": 72}
                                """.formatted(productId("PERSO-STD"), amount, c.disbursementId(), c.repaymentId())))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String appId = objectMapper.readTree(created).get("id").asString();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk());
        return appId;
    }

    private ApplicationStatus statusOf(String appId) {
        return applications.findById(UUID.fromString(appId)).orElseThrow().getStatus();
    }

    @Test
    void excellentProfileIsAutoApprovedAtSubmission() throws Exception {
        Customer c = customer("LEVEL_3", LocalDate.of(1990, 1, 1));
        String appId = submitProfile(c, 1_000_000);

        assertThat(statusOf(appId)).isEqualTo(ApplicationStatus.APPROVED);
        mockMvc.perform(get("/api/v1/applications/" + appId + "/scoring")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grade").value("A"))
                .andExpect(jsonPath("$.recommendation").value("AUTO_APPROVE"));
    }

    @Test
    void fincoreOutageDegradesToManualReview() throws Exception {
        Customer c = customer("LEVEL_3", LocalDate.of(1990, 1, 1));
        gateway.failBehavior = true;
        String appId = submitProfile(c, 1_000_000);

        assertThat(statusOf(appId)).isEqualTo(ApplicationStatus.UNDER_REVIEW);
        var result = results.findFirstByApplicationIdOrderByComputedAtDesc(UUID.fromString(appId)).orElseThrow();
        assertThat(result.getReasonCodes()).contains("DEGRADED-FINCORE");
        assertThat(result.getFactors()).contains("UNAVAILABLE");
    }

    @Test
    void underageApplicantIsAutoRejectedByKnockout() throws Exception {
        Customer c = customer("LEVEL_3", LocalDate.of(2015, 1, 1)); // ~11 ans
        String appId = submitProfile(c, 1_000_000);

        assertThat(statusOf(appId)).isEqualTo(ApplicationStatus.AUTO_REJECTED);
        var result = results.findFirstByApplicationIdOrderByComputedAtDesc(UUID.fromString(appId)).orElseThrow();
        assertThat(result.getKnockouts()).contains("KO-AGE-MIN");
    }

    @Test
    void counterProposalWhenAmountExceedsDtiCapacity() throws Exception {
        // Revenu faible côté demande : on crée un profil à revenu modeste via le corps complet.
        Customer c = customer("LEVEL_3", LocalDate.of(1990, 1, 1));
        String created = mockMvc.perform(post("/api/v1/applications")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productId": %d, "requestedAmount": 4000000, "requestedTermMonths": 36,
                                 "disbursementAccountId": "%s", "repaymentAccountId": "%s",
                                 "monthlyNetIncome": 300000, "otherMonthlyObligations": 0,
                                 "employmentType": "CDI", "employerName": "ACME", "seniorityMonths": 72}
                                """.formatted(productId("PERSO-STD"), c.disbursementId(), c.repaymentId())))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String appId = objectMapper.readTree(created).get("id").asString();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk());

        // CA-SCO-04 : le montant éligible proposé respecte le plafond DTI (33 %).
        var result = results.findFirstByApplicationIdOrderByComputedAtDesc(UUID.fromString(appId)).orElseThrow();
        assertThat(result.getMaxEligibleAmount()).isNotNull();
        assertThat(result.getMaxEligibleAmount()).isLessThan(new java.math.BigDecimal("4000000"));
        assertThat(result.getReasonCodes()).contains("COUNTER_PROPOSAL");
    }

    @Test
    void rescoreCreatesNewResultAndKeepsOldOne() throws Exception {
        Customer c = customer("LEVEL_3", LocalDate.of(1990, 1, 1));
        String appId = submitProfile(c, 1_000_000);
        UUID firstId = results.findFirstByApplicationIdOrderByComputedAtDesc(UUID.fromString(appId))
                .orElseThrow().getId();

        mockMvc.perform(post("/api/v1/applications/" + appId + "/rescore")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "LOAN_OFFICER")))
                .andExpect(status().isOk());

        List<?> all = results.findAll().stream()
                .filter(r -> r.getApplicationId().equals(UUID.fromString(appId))).toList();
        assertThat(all).hasSize(2);
        assertThat(results.findById(firstId)).isPresent(); // l'ancien résultat est intact
    }

    @Test
    void activatingNewScorecardDoesNotRewriteOldResults() throws Exception {
        Customer c = customer("LEVEL_3", LocalDate.of(1990, 1, 1));
        String appId = submitProfile(c, 1_000_000);
        var before = results.findFirstByApplicationIdOrderByComputedAtDesc(UUID.fromString(appId)).orElseThrow();
        UUID oldScorecardId = before.getScorecardVersionId();
        int oldScore = before.getScore();

        // ADMIN crée une copie DRAFT de la grille active puis l'active.
        String definition = scorecards.findByStatus(ScorecardVersion.Status.ACTIVE).orElseThrow().getDefinition();
        String created = mockMvc.perform(post("/api/v1/admin/scorecards")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definition\": " + definition + "}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String newId = objectMapper.readTree(created).get("id").asString();

        mockMvc.perform(post("/api/v1/admin/scorecards/" + newId + "/activate")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // CA-SCO-03 : l'ancien résultat est inchangé et toujours lié à l'ancienne version.
        var after = results.findById(before.getId()).orElseThrow();
        assertThat(after.getScorecardVersionId()).isEqualTo(oldScorecardId);
        assertThat(after.getScore()).isEqualTo(oldScore);

        // Un CUSTOMER ne peut pas administrer les grilles.
        mockMvc.perform(post("/api/v1/admin/scorecards")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"definition\": " + definition + "}"))
                .andExpect(status().isForbidden());
    }
}
