package com.wince.loancore.application.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.application.application.ApplicationService;
import com.wince.loancore.application.domain.ApplicationStatus;
import com.wince.loancore.application.infrastructure.LoanApplicationRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * Workflow L3 de bout en bout via l'API (FinCore simulé par le faux
 * `@Primary`) : RG-APP-01..09, CA-APP-01 (quatre-yeux), CA-APP-02
 * (seuil superviseur), CA-APP-03 (documents), appartenance (§6).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class ApplicationWorkflowApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private LoanApplicationRepository applications;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private final FakeCoreBankingGatewayConfig.FakeGateway gateway = FakeCoreBankingGatewayConfig.GATEWAY;

    @BeforeEach
    void resetGateway() {
        gateway.reset();
    }

    // ── Helpers ────────────────────────────────────────────────────────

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

    /** Crée un client FinCore factice avec ses deux comptes XOF actifs. */
    private record TestCustomer(UUID id, UUID disbursementId, UUID repaymentId) {
    }

    private TestCustomer registerCustomer(String kycLevel) {
        UUID id = UUID.randomUUID();
        gateway.registerCustomer(id, kycLevel);
        return new TestCustomer(id,
                gateway.registerAccount(id, "XOF", "ACTIVE"),
                gateway.registerAccount(id, "XOF", "ACTIVE"));
    }

    private String createBody(TestCustomer c, long productId, long amount, int term) {
        return """
                {"productId": %d, "requestedAmount": %d, "requestedTermMonths": %d,
                 "purpose": "Besoin personnel", "disbursementAccountId": "%s",
                 "repaymentAccountId": "%s", "monthlyNetIncome": 800000,
                 "otherMonthlyObligations": 50000, "employmentType": "CDI",
                 "employerName": "ACME", "seniorityMonths": 36}
                """.formatted(productId, amount, term, c.disbursementId(), c.repaymentId());
    }

    private String createDraft(TestCustomer c, long productId, long amount, int term) throws Exception {
        String body = mockMvc.perform(post("/api/v1/applications")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(c, productId, amount, term)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asString();
    }

    private void submit(TestCustomer c, String appId) throws Exception {
        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk());
    }

    // ── Tests ──────────────────────────────────────────────────────────

    @Test
    void draftThenSubmitFreezesKycSnapshot() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        String appId = createDraft(c, productId("PERSO-STD"), 1_000_000, 12);

        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.kycLevelSnapshot").value("LEVEL_2"));

        // RG-APP-02 : une fois soumise, la demande n'est plus modifiable par le client.
        mockMvc.perform(put("/api/v1/applications/" + appId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"monthlyNetIncome\": 900000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ILLEGAL_STATE_TRANSITION"));
    }

    @Test
    void customerCannotSeeAnotherCustomersApplication() throws Exception {
        TestCustomer owner = registerCustomer("LEVEL_2");
        TestCustomer other = registerCustomer("LEVEL_2");
        String appId = createDraft(owner, productId("PERSO-STD"), 1_000_000, 12);

        mockMvc.perform(get("/api/v1/applications/" + appId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(other.id(), "CUSTOMER")))
                .andExpect(status().isNotFound()) // 404, jamais 403 (§6)
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // Le staff, lui, voit le dossier.
        mockMvc.perform(get("/api/v1/applications/" + appId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "LOAN_OFFICER")))
                .andExpect(status().isOk());
    }

    @Test
    void insufficientKycBlocksSubmit() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_1"); // PERSO-STD exige LEVEL_2
        String appId = createDraft(c, productId("PERSO-STD"), 1_000_000, 12);

        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("KYC_LEVEL_INSUFFICIENT"));
    }

    @Test
    void amountOutOfRangeRejectedAtCreation() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        mockMvc.perform(post("/api/v1/applications")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody(c, productId("PERSO-STD"), 100, 12)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AMOUNT_OUT_OF_RANGE"));
    }

    @Test
    void accountOfAnotherCustomerRejected() throws Exception {
        TestCustomer owner = registerCustomer("LEVEL_2");
        TestCustomer thief = registerCustomer("LEVEL_2");
        String body = createBody(thief, productId("PERSO-STD"), 1_000_000, 12)
                .replace(thief.disbursementId().toString(), owner.disbursementId().toString());

        mockMvc.perform(post("/api/v1/applications")
                        .header(HttpHeaders.AUTHORIZATION, bearer(thief.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void documentsAreValidatedAndHashed() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        String appId = createDraft(c, productId("PERSO-STD"), 1_000_000, 12);
        byte[] pdf = "%PDF-1.4 contenu factice".getBytes(StandardCharsets.UTF_8);

        String expectedSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdf));
        mockMvc.perform(multipart("/api/v1/applications/" + appId + "/documents")
                        .file(new MockMultipartFile("file", "id.pdf", "application/pdf", pdf))
                        .param("docType", "ID_CARD")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sha256").value(expectedSha));

        // CA-APP-03 : 6 Mo refusés.
        mockMvc.perform(multipart("/api/v1/applications/" + appId + "/documents")
                        .file(new MockMultipartFile("file", "big.pdf", "application/pdf",
                                new byte[6_000_000]))
                        .param("docType", "OTHER")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isBadRequest());

        // CA-APP-03 : un exécutable (mauvais type MIME) refusé.
        mockMvc.perform(multipart("/api/v1/applications/" + appId + "/documents")
                        .file(new MockMultipartFile("file", "evil.exe",
                                "application/x-msdownload", pdf))
                        .param("docType", "OTHER")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void secondActiveApplicationOnSameProductRejected() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        long product = productId("PERSO-STD");
        submit(c, createDraft(c, product, 1_000_000, 12));

        String second = createDraft(c, product, 500_000, 6);
        mockMvc.perform(post("/api/v1/applications/" + second + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ACTIVE_APPLICATION_EXISTS"));
    }

    @Test
    void fourEyesPreparerCannotDecide() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        String appId = createDraft(c, productId("PERSO-STD"), 1_000_000, 12);
        submit(c, appId);

        UUID officer = UUID.randomUUID();
        UUID manager = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/start-review")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer, "LOAN_OFFICER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_REVIEW"));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/prepare-decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer, "LOAN_OFFICER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"proposedDecision\": \"APPROVED\"}"))
                .andExpect(status().isOk());

        // CA-APP-01 : le préparateur ne peut pas décider.
        mockMvc.perform(post("/api/v1/applications/" + appId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer, "LOAN_OFFICER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"APPROVED\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SEPARATION_OF_DUTIES_VIOLATION"));

        // Un autre décideur (manager) peut valider.
        mockMvc.perform(post("/api/v1/applications/" + appId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(manager, "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }

    @Test
    void supervisorThresholdRequiresCreditManager() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_3");
        // CA-APP-02 : 6 000 000 XOF approuvé par un LOAN_OFFICER → refusé.
        String appId = createDraft(c, productId("PME-INV"), 6_000_000, 36);
        submit(c, appId);

        UUID officer1 = UUID.randomUUID();
        UUID officer2 = UUID.randomUUID();
        UUID manager = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/start-review")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer1, "LOAN_OFFICER")))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/applications/" + appId + "/prepare-decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer1, "LOAN_OFFICER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"proposedDecision\": \"APPROVED\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/applications/" + appId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer2, "LOAN_OFFICER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"APPROVED\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("SUPERVISOR_APPROVAL_REQUIRED"));

        mockMvc.perform(post("/api/v1/applications/" + appId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(manager, "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"APPROVED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedAmount").value(6_000_000));
    }

    @Test
    void rejectionMustBeMotivated() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        String appId = createDraft(c, productId("PERSO-STD"), 1_000_000, 12);
        submit(c, appId);
        UUID officer = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/start-review")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer, "LOAN_OFFICER")))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/applications/" + appId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"REJECTED\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/applications/" + appId + "/decision")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\": \"REJECTED\", \"decisionReason\": \"DTI_TOO_HIGH\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    void needsInfoRoundTripAndExpiry() throws Exception {
        TestCustomer c = registerCustomer("LEVEL_2");
        String appId = createDraft(c, productId("PERSO-STD"), 1_000_000, 12);
        submit(c, appId);
        UUID officer = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/applications/" + appId + "/request-info")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer, "LOAN_OFFICER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Bulletin de salaire manquant\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NEEDS_INFO"));

        // Le client complète puis resoumet → retour en revue.
        mockMvc.perform(put("/api/v1/applications/" + appId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"monthlyNetIncome\": 850000}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UNDER_REVIEW"));

        // RG-APP-07 : une NEEDS_INFO vieillie de 16 jours expire au batch.
        mockMvc.perform(post("/api/v1/applications/" + appId + "/request-info")
                        .header(HttpHeaders.AUTHORIZATION, bearer(officer, "LOAN_OFFICER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Encore un justificatif\"}"))
                .andExpect(status().isOk());
        var app = applications.findById(UUID.fromString(appId)).orElseThrow();
        app.setNeedsInfoAt(Instant.now().minus(16, ChronoUnit.DAYS));
        applications.save(app);

        assertThat(applicationService.expireStaleNeedsInfo()).isGreaterThanOrEqualTo(1);
        assertThat(applications.findById(UUID.fromString(appId)).orElseThrow().getStatus())
                .isEqualTo(ApplicationStatus.EXPIRED);
    }
}
