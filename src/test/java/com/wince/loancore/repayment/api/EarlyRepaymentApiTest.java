package com.wince.loancore.repayment.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.application.api.FakeCoreBankingGatewayConfig;
import com.wince.loancore.integration.domain.CoreBankingGateway.PostingEntry;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import java.math.BigDecimal;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * L8 / F-L9 : devis de solde (CA-EAR-01), remboursement anticipé total
 * (RG-EAR-02), partiel avec recalcul d'échéancier (RG-EAR-03, CA-EAR-02) et
 * rééchelonnement (RG-RES-01).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class EarlyRepaymentApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LoanRepository loans;

    @Autowired
    private RepaymentInstallmentRepository installments;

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
        gateway.postingExecutions = 0; // seuls les postings L8 sont comptés ensuite
        return loans.findById(loan.getId()).orElseThrow();
    }

    private JsonNode earlyRepay(Customer c, Loan loan, String amount, String mode,
                                String key) throws Exception {
        String body = amount == null
                ? "{}"
                : "{\"amount\": " + amount + (mode == null ? "" : ", \"mode\": \"" + mode + "\"") + "}";
        var result = mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/early-repayment")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        if (result.getResponse().getStatus() != 200) {
            throw new AssertionError("HTTP " + result.getResponse().getStatus() + " : "
                    + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private List<RepaymentInstallment> schedule(Loan loan) {
        return installments.findByLoanIdOrderByNumberAsc(loan.getId());
    }

    private long openCount(Loan loan) {
        return schedule(loan).stream().filter(i -> i.scheduledRemaining().signum() > 0).count();
    }

    private BigDecimal sumRemainingPrincipal(Loan loan) {
        return schedule(loan).stream().map(RepaymentInstallment::remainingPrincipal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal sumPrincipalDue(Loan loan) {
        return schedule(loan).stream().map(RepaymentInstallment::getPrincipalDue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal totalRemaining(Loan loan) {
        return schedule(loan).stream().map(RepaymentInstallment::totalRemaining)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ── Tests ───────────────────────────────────────────────────────

    @Test
    void payoffQuoteIsSumOfComponents() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        LocalDate due = schedule(loan).get(0).getDueDate();
        LocalDate asOf = due.plusDays(15);

        String body = mockMvc.perform(get("/api/v1/loans/" + loan.getId()
                                + "/payoff-quote?date=" + asOf)
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode quote = objectMapper.readTree(body);

        // CA-EAR-01 : composantes exactes, intérêts courus 30/360 > 0
        // (la convention 30/360 elle-même est vérifiée dans
        // EarlyRepaymentServiceTest, indépendamment de la date du jour).
        assertThat(quote.get("principal").decimalValue()).isEqualByComparingTo("1000000");
        assertThat(quote.get("accruedInterest").decimalValue()).isGreaterThan(BigDecimal.ZERO);
        assertThat(quote.get("penalties").decimalValue()).isEqualByComparingTo("0");
        // Indemnité 2 % = 20 000, plafonnée aux intérêts restants (66 186).
        assertThat(quote.get("earlyRepaymentIndemnity").decimalValue())
                .isEqualByComparingTo("20000");
        assertThat(quote.get("total").decimalValue()).isEqualByComparingTo(
                quote.get("principal").decimalValue()
                        .add(quote.get("accruedInterest").decimalValue())
                        .add(quote.get("penalties").decimalValue())
                        .add(quote.get("earlyRepaymentIndemnity").decimalValue()));

        // §6 : un autre client reçoit 404, jamais 403.
        mockMvc.perform(get("/api/v1/loans/" + loan.getId() + "/payoff-quote")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CUSTOMER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void fullEarlyRepaymentClosesLoanAndCancelsInstallments() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);

        JsonNode result = earlyRepay(c, loan, null, null, "early-full-1");
        assertThat(result.get("mode").asString()).isEqualTo("FULL");
        assertThat(result.get("totalPaid").decimalValue()).isEqualByComparingTo("1020000");

        Loan closed = loans.findById(loan.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(LoanStatus.CLOSED);
        assertThat(closed.getOutstandingPrincipal()).isEqualByComparingTo("0");
        assertThat(schedule(loan)).allMatch(RepaymentInstallment::isFullyPaid);

        // Posting équilibré : débit 1 020 000 = crédits (capital + indemnité).
        var request = gateway.requestsByKey.get("lc-ear-" + result.get("paymentId").asString());
        BigDecimal debits = request.entries().stream().filter(e -> "DEBIT".equals(e.direction()))
                .map(PostingEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = request.entries().stream().filter(e -> "CREDIT".equals(e.direction()))
                .map(PostingEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(debits).isEqualByComparingTo("1020000");
        assertThat(credits).isEqualByComparingTo(debits);

        mockMvc.perform(get("/api/v1/loans/" + loan.getId() + "/balance-certificate.pdf")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk());

        // Rejeu de la même clé : un seul débit FinCore.
        earlyRepay(c, loan, null, null, "early-full-1");
        assertThat(gateway.postingExecutions).isEqualTo(1);
    }

    @Test
    void partialEarlyRepaymentRecomputesRemainingSchedule() throws Exception {
        Customer c1 = customer();
        Loan reduceInstallment = activeLoan(c1);
        BigDecimal firstBefore = schedule(reduceInstallment).get(0).getPrincipalDue()
                .add(schedule(reduceInstallment).get(0).getInterestDue())
                .add(schedule(reduceInstallment).get(0).getInsuranceDue());

        JsonNode first = earlyRepay(c1, reduceInstallment, "900000", "REDUCE_INSTALLMENT",
                "early-part-1");
        assertThat(first.get("mode").asString()).isEqualTo("REDUCE_INSTALLMENT");
        // Même durée restante, mensualité réduite (jamais supérieure à l'ancienne).
        assertThat(schedule(reduceInstallment).stream()
                .filter(i -> i.scheduledRemaining().signum() > 0)
                .findFirst().orElseThrow().totalRemaining())
                .isLessThanOrEqualTo(firstBefore);

        // Invariants RG-REP-05 : le capital restant est celui du grand livre.
        Loan fresh = loans.findById(reduceInstallment.getId()).orElseThrow();
        assertThat(sumRemainingPrincipal(reduceInstallment))
                .isEqualByComparingTo(fresh.getOutstandingPrincipal());
        assertThat(sumPrincipalDue(reduceInstallment)).isEqualByComparingTo(fresh.getPrincipal());
    }

    @Test
    void reduceTermShortensDurationAndSettlesToZero() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);

        earlyRepay(c, loan, "900000", "REDUCE_TERM", "early-term-1");

        // CA-EAR-02 : le nombre d'échéances restantes a diminué.
        assertThat(openCount(loan)).isLessThan(12);
        Loan fresh = loans.findById(loan.getId()).orElseThrow();
        assertThat(sumRemainingPrincipal(loan)).isEqualByComparingTo(fresh.getOutstandingPrincipal());

        // CA-EAR-02 : après solde, capital restant final = 0.
        BigDecimal rest = totalRemaining(loan);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "early-term-settle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": " + rest.toPlainString() + "}"))
                .andExpect(status().isOk());
        Loan settled = loans.findById(loan.getId()).orElseThrow();
        assertThat(settled.getStatus()).isEqualTo(LoanStatus.CLOSED);
        assertThat(settled.getOutstandingPrincipal()).isEqualByComparingTo("0");
    }

    @Test
    void partialEarlyRepaymentRequiresMode() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/early-repayment")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "early-no-mode")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 200000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }

    @Test
    void rescheduleRequiresManagerReasonAndDelinquency() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        loan.setDaysPastDue(20);
        loans.save(loan);

        // Rôle COLLECTOR interdit (matrice §6).
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/reschedule")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "COLLECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extraMonths\": 6, \"reason\": \"chômage\"}"))
                .andExpect(status().isForbidden());

        String manager = bearer(UUID.randomUUID(), "CREDIT_MANAGER");
        // Motif obligatoire.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/reschedule")
                        .header(HttpHeaders.AUTHORIZATION, manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extraMonths\": 6, \"reason\": \" \"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/reschedule")
                        .header(HttpHeaders.AUTHORIZATION, manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"extraMonths\": 6, \"reason\": \"perte d'emploi temporaire\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previousTermMonths").value(12))
                .andExpect(jsonPath("$.newTermMonths").value(18));

        Loan rescheduled = loans.findById(loan.getId()).orElseThrow();
        assertThat(rescheduled.isRestructured()).isTrue();
        assertThat(rescheduled.getStatus()).isEqualTo(LoanStatus.ACTIVE);
        assertThat(openCount(loan)).isEqualTo(18);
        assertThat(sumPrincipalDue(loan)).isEqualByComparingTo(rescheduled.getPrincipal());
    }
}
