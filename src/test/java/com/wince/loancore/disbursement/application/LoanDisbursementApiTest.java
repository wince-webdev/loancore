package com.wince.loancore.disbursement.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.application.api.FakeCoreBankingGatewayConfig;
import com.wince.loancore.compliance.domain.AuditLog;
import com.wince.loancore.compliance.infrastructure.AuditLogRepository;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.contract.application.ContractPdfService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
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
 * L5 de bout en bout : contrat émis à l'approbation (PDF + SHA-256),
 * signature + décaissement orchestré, injection de pannes
 * (CA-DSB-01 timeout après exécution, CA-DSB-02 refus 409), reprise
 * (CA-DSB-03) et réconciliation (RG-INT-06).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class LoanDisbursementApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LoanRepository loans;

    @Autowired
    private RepaymentInstallmentRepository installments;

    @Autowired
    private LoanLedgerEntryRepository ledger;

    @Autowired
    private AuditLogRepository auditLogs;

    @Autowired
    private DisbursementService disbursementService;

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

    private Customer customer() {
        UUID id = UUID.randomUUID();
        gateway.registerCustomer(id, "LEVEL_3", LocalDate.of(1990, 1, 1));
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

    /** Soumet un dossier excellent → auto-approuvé → prêt CONTRACT_ISSUED. */
    private Loan approvedLoan(Customer c) throws Exception {
        String created = mockMvc.perform(post("/api/v1/applications")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"productId": %d, "requestedAmount": 1000000, "requestedTermMonths": 12,
                                 "disbursementAccountId": "%s", "repaymentAccountId": "%s",
                                 "monthlyNetIncome": 2000000, "otherMonthlyObligations": 0,
                                 "employmentType": "CDI", "employerName": "ACME", "seniorityMonths": 72}
                                """.formatted(productId("PERSO-STD"), c.disbursementId(), c.repaymentId())))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String appId = objectMapper.readTree(created).get("id").asString();
        mockMvc.perform(post("/api/v1/applications/" + appId + "/submit")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
        return loans.findByApplicationId(UUID.fromString(appId)).orElseThrow();
    }

    @Test
    void contractIsIssuedWithPdfHashAtApproval() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);

        assertThat(loan.getStatus()).isEqualTo(LoanStatus.CONTRACT_ISSUED);
        assertThat(loan.getLoanNumber()).startsWith("LN-");
        assertThat(loan.getContractSha256()).hasSize(64);
        assertThat(loan.getContractValidUntil()).isEqualTo(LocalDate.now().plusDays(7));

        String pdf = mockMvc.perform(get("/api/v1/loans/" + loan.getId() + "/contract.pdf")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        byte[] pdfBytes = mockMvc.perform(get("/api/v1/loans/" + loan.getId() + "/contract.pdf")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(ContractPdfService.sha256Hex(pdfBytes)).isEqualTo(loan.getContractSha256());
        assertThat(new String(pdfBytes, StandardCharsets.ISO_8859_1)).startsWith("%PDF");
        assertThat(pdf).isNotEmpty();
    }

    @Test
    void signDisbursesExactly_onceWithBalancedPosting() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);

        // Code invalide → 400.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"abc\"}"))
                .andExpect(status().isBadRequest());

        // Signature valide → décaissement ACTIVE, une seule exécution FinCore.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        assertThat(gateway.postingExecutions).isEqualTo(1);
        var request = gateway.requestsByKey.values().stream().findFirst().orElseThrow();
        BigDecimal debits = request.entries().stream().filter(e -> "DEBIT".equals(e.direction()))
                .map(com.wince.loancore.integration.domain.CoreBankingGateway.PostingEntry::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = request.entries().stream().filter(e -> "CREDIT".equals(e.direction()))
                .map(com.wince.loancore.integration.domain.CoreBankingGateway.PostingEntry::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(debits).isEqualByComparingTo(credits);
        assertThat(debits).isEqualByComparingTo("1000000");

        // Échéancier persisté : 12 lignes, Σ capital = principal.
        var schedule = installments.findByLoanIdOrderByNumberAsc(loan.getId());
        assertThat(schedule).hasSize(12);
        assertThat(schedule.stream().map(i -> i.getPrincipalDue())
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1000000");

        // Sous-grand-livre : une écriture DISBURSEMENT cohérente.
        var entries = ledger.findByLoanIdOrderByIdAsc(loan.getId());
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).getEntryType()).isEqualTo(LoanLedgerEntry.EntryType.DISBURSEMENT);
        assertThat(entries.get(0).getFincorePostingId()).isNotNull();
    }

    @Test
    void timeoutAfterExecutionRetryDoesNotDoubleDisburse() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.TIMEOUT_AFTER_EXECUTE;

        // CA-DSB-01 : FinCore a exécuté mais LoanCore n'a pas vu la réponse.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isServiceUnavailable());
        assertThat(loans.findById(loan.getId()).orElseThrow().getStatus())
                .isEqualTo(LoanStatus.DISBURSING);
        assertThat(gateway.postingExecutions).isEqualTo(1);

        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.SUCCESS;
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/disbursement/retry")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(gateway.postingExecutions).isEqualTo(1); // toujours une seule exécution
        assertThat(installments.findByLoanIdOrderByNumberAsc(loan.getId())).hasSize(12);
    }

    @Test
    void businessRefusalMarksDisbursementFailedWithoutSchedule() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.BUSINESS_409;

        // CA-DSB-02 : 409 ACCOUNT_NOT_ACTIVE côté FinCore.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISBURSEMENT_FAILED"));
        assertThat(installments.findByLoanIdOrderByNumberAsc(loan.getId())).isEmpty();

        // Relance après correction : le manager débloque le prêt.
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.SUCCESS;
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/disbursement/retry")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void stuckDisbursingLoanIsRecoveredFromFinCorePosting() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.TIMEOUT_AFTER_EXECUTE;
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isServiceUnavailable());

        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.SUCCESS;
        int recovered = disbursementService.recoverStuckDisbursements();

        assertThat(recovered).isGreaterThanOrEqualTo(1);
        assertThat(loans.findById(loan.getId()).orElseThrow().getStatus())
                .isEqualTo(LoanStatus.ACTIVE);
        assertThat(gateway.postingExecutions).isEqualTo(1);
    }

    @Test
    void reconciliationDetectsAmountMismatch() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isOk());

        gateway.tamperPostingAmount(loan.getLoanNumber() + ":DISB", new BigDecimal("999999"));
        int mismatches = disbursementService.reconcileYesterday();

        assertThat(mismatches).isGreaterThanOrEqualTo(1);
        assertThat(auditLogs.findAll()).extracting(AuditLog::getAction)
                .contains("RECON_MISMATCH");
    }

    @Test
    void otherCustomerCannotReadLoan() throws Exception {
        Customer c = customer();
        Loan loan = approvedLoan(c);
        mockMvc.perform(get("/api/v1/loans/" + loan.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CUSTOMER")))
                .andExpect(status().isNotFound());
    }
}
