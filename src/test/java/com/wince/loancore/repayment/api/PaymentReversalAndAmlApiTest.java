package com.wince.loancore.repayment.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.application.api.FakeCoreBankingGatewayConfig;
import com.wince.loancore.compliance.application.AmlMonitoringService;
import com.wince.loancore.compliance.infrastructure.AmlAlertRepository;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * L9 : contre-passation d'un paiement (matrice §6) et alertes AML crédit
 * (RG-AML-01 : LOAN-AML-002 remboursement total anticipé &lt; 30 j,
 * LOAN-AML-003 trois remboursements par des tiers).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class PaymentReversalAndAmlApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LoanRepository loans;

    @Autowired
    private RepaymentInstallmentRepository installments;

    @Autowired
    private PaymentRepository payments;

    @Autowired
    private LoanLedgerEntryRepository ledger;

    @Autowired
    private AmlAlertRepository amlAlerts;

    @Autowired
    private AmlMonitoringService aml;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private final FakeCoreBankingGatewayConfig.FakeGateway gateway =
            FakeCoreBankingGatewayConfig.GATEWAY;

    @BeforeEach
    void resetGateway() {
        gateway.reset();
    }

    // ── Helpers ─────────────────────────────────────────────────────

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
                .andExpect(status().isOk());
        return loans.findByApplicationId(UUID.fromString(appId)).orElseThrow();
    }

    private Loan activeLoan(Customer c) throws Exception {
        Loan loan = approvedLoan(c);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isOk());
        return loans.findById(loan.getId()).orElseThrow();
    }

    private String repay(Customer c, Loan loan, String amount, String key) throws Exception {
        return mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": " + amount + "}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private BigDecimal totalRemaining(Loan loan) {
        return installments.findByLoanIdOrderByNumberAsc(loan.getId()).stream()
                .map(com.wince.loancore.loan.domain.RepaymentInstallment::totalRemaining)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ── Tests ───────────────────────────────────────────────────────

    @Test
    void reversalRestoresAllocationAndLedger() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        BigDecimal originalOutstanding = loan.getOutstandingPrincipal();
        String body = repay(c, loan, "100000", "rev-source-1");
        UUID paymentId = UUID.fromString(objectMapper.readTree(body).get("paymentId").asString());
        assertThat(loans.findById(loan.getId()).orElseThrow().getOutstandingPrincipal())
                .isLessThan(originalOutstanding);

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/reversal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"erreur de compte débité\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        assertThat(payments.findById(paymentId).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.REVERSED);
        // Le capital restant revient exactement à son état initial.
        assertThat(loans.findById(loan.getId()).orElseThrow().getOutstandingPrincipal())
                .isEqualByComparingTo(originalOutstanding);
        assertThat(installments.findByLoanIdOrderByNumberAsc(loan.getId()).get(0)
                .getPrincipalPaid()).isEqualByComparingTo("0");
        BigDecimal reversed = ledger.findByLoanIdOrderByIdAsc(loan.getId()).stream()
                .filter(e -> e.getEntryType() == LoanLedgerEntry.EntryType.REVERSAL)
                .map(LoanLedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(reversed).isEqualByComparingTo("100000");

        // Déjà contre-passé : conflit, pas de second posting.
        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/reversal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"doublon\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void reversalRequiresManagerRoleAndReason() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        String body = repay(c, loan, "50000", "rev-source-2");
        UUID paymentId = UUID.fromString(objectMapper.readTree(body).get("paymentId").asString());

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/reversal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "COLLECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"test\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/reversal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \" \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void reversalRefusedForSettlingPayment() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        String body = repay(c, loan, totalRemaining(loan).toPlainString(), "settle-1");
        UUID paymentId = UUID.fromString(objectMapper.readTree(body).get("paymentId").asString());

        mockMvc.perform(post("/api/v1/payments/" + paymentId + "/reversal")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"trop tard\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void earlyFullRepaymentRaisesAmlAlert() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/early-repayment")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "aml-early-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());

        assertThat(amlAlerts.existsByRuleCodeAndLoanId("LOAN-AML-002", loan.getId())).isTrue();
        mockMvc.perform(get("/api/v1/compliance/alerts")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "AUDITOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.ruleCode=='LOAN-AML-002')]").exists());
        mockMvc.perform(get("/api/v1/compliance/alerts")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CUSTOMER")))
                .andExpect(status().isForbidden());

        // Traitement : AUDITOR en lecture seule (403), CREDIT_MANAGER peut clore.
        UUID alertId = amlAlerts.findAll().stream()
                .filter(a -> a.getRuleCode().equals("LOAN-AML-002"))
                .findFirst().orElseThrow().getId();
        mockMvc.perform(patch("/api/v1/compliance/alerts/" + alertId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "AUDITOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REVIEWED\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/compliance/alerts/" + alertId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REVIEWED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVIEWED"));
        // Statut hors vocabulaire → 400.
        mockMvc.perform(patch("/api/v1/compliance/alerts/" + alertId)
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"OPEN\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void threeThirdPartyRepaymentsRaiseAmlAlert() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (int i = 0; i < 3; i++) {
            tx.execute(status -> {
                Payment thirdParty = new Payment();
                thirdParty.setLoanId(loan.getId());
                thirdParty.setIdempotencyKey("aml-third-" + UUID.randomUUID());
                thirdParty.setAmount(new BigDecimal("10000"));
                thirdParty.setChannel(com.wince.loancore.repayment.domain.PaymentChannel.THIRD_PARTY);
                thirdParty.setStatus(PaymentStatus.COMPLETED);
                thirdParty.setPaidBy(UUID.randomUUID()); // tiers, pas le client
                thirdParty.setCompletedAt(Instant.now());
                payments.save(thirdParty);
                aml.afterPayment(loan, thirdParty);
                return null;
            });
        }
        assertThat(amlAlerts.existsByRuleCodeAndLoanId("LOAN-AML-003", loan.getId())).isTrue();
    }
}
