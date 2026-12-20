package com.wince.loancore.reporting.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.application.api.FakeCoreBankingGatewayConfig;
import com.wince.loancore.batch.infrastructure.JobRunRepository;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.repayment.application.CollectionService;
import com.wince.loancore.repayment.application.RepaymentService;
import com.wince.loancore.repayment.infrastructure.CollectionAttemptRepository;
import com.wince.loancore.reporting.application.ReportingService;
import com.wince.loancore.reporting.application.ReportingService.AgingBucket;
import com.wince.loancore.reporting.application.ReportingService.ProvisioningLine;
import com.wince.loancore.reporting.application.RiskService;
import com.wince.loancore.reporting.domain.RiskSnapshot;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * L6 / F-L8 + F-L10 : retards, classification, pénalités plafonnées
 * (CA-COL-01), rejeu d'une journée (CA-COL-02), plan de prélèvement
 * J/J+1/J+3/J+7, et rapports PAR30/PAR90/provisions calculés à la main
 * (CA-RPT-01).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class RiskAndReportingApiTest {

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
    private CollectionAttemptRepository attempts;

    @Autowired
    private JobRunRepository jobRuns;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RiskService risk;

    @Autowired
    private CollectionService collection;

    @Autowired
    private RepaymentService repaymentService;

    @Autowired
    private ReportingService reporting;

    @Autowired
    private com.wince.loancore.reporting.infrastructure.InterestAccrualRepository accruals;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private final FakeCoreBankingGatewayConfig.FakeGateway gateway =
            FakeCoreBankingGatewayConfig.GATEWAY;

    /**
     * Chaque test démarre sur un portefeuille vide : les rapports globaux sont
     * ainsi déterministes. {@code TRUNCATE ... CASCADE} contourne le trigger
     * d'immuabilité du sous-grand-livre (qui interdit DELETE) et vide les
     * tables dépendantes par clé étrangère.
     */
    @BeforeEach
    void clean() {
        gateway.reset();
        jdbc.execute("TRUNCATE TABLE loan, risk_snapshot CASCADE");
        jobRuns.deleteAll();
    }

    // ── Helpers (mêmes conventions que les tests L5) ─────────────────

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

    // ── F-L8 : retards, classification, pénalités ───────────────────

    @Test
    void classificationFollowsDpdTableAndPenaltyIsCapped() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        UUID loanId = loan.getId();
        RepaymentInstallment first = installments.findByLoanIdOrderByNumberAsc(loanId).get(0);
        LocalDate due = first.getDueDate();
        BigDecimal base = first.getPrincipalDue().add(first.getInterestDue())
                .add(first.getInsuranceDue());
        BigDecimal cap = base.multiply(new BigDecimal("0.10")).setScale(0, RoundingMode.DOWN);

        risk.runDailyRisk(due.minusDays(1));
        assertClass(loanId, 0, "PERFORMING", LoanStatus.ACTIVE);

        risk.runDailyRisk(due.plusDays(5));   // 5 j de retard, grâce 3 j
        assertClass(loanId, 5, "WATCH", LoanStatus.ACTIVE);
        BigDecimal afterFive = penalty(loanId);
        assertThat(afterFive).isGreaterThan(BigDecimal.ZERO);
        assertThat(afterFive).isLessThanOrEqualTo(cap);

        risk.runDailyRisk(due.plusDays(31));
        assertClass(loanId, 31, "SUBSTANDARD", LoanStatus.ACTIVE);

        risk.runDailyRisk(due.plusDays(61));
        assertClass(loanId, 61, "DOUBTFUL", LoanStatus.ACTIVE);

        risk.runDailyRisk(due.plusDays(91));
        assertClass(loanId, 91, "LOSS", LoanStatus.DEFAULTED);

        // Loin dans le temps : la pénalité ne dépasse jamais le plafond.
        risk.runDailyRisk(due.plusDays(200));
        assertThat(penalty(loanId)).isEqualByComparingTo(cap);
    }

    @Test
    void runningTheSameBusinessDayTwiceChangesNothing() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        LocalDate due = installments.findByLoanIdOrderByNumberAsc(loan.getId())
                .get(0).getDueDate();

        risk.runDailyRisk(due.plusDays(10));
        BigDecimal penalty = penalty(loan.getId());
        long penaltyEntries = penaltyAccruals(loan.getId());

        // Couru du jour : encours × 12 % / 360 = 333 XOF, une seule ligne.
        assertThat(accruals.existsByLoanIdAndAccrualDate(loan.getId(), due.plusDays(10))).isTrue();
        var accrualsBefore = accruals.findByLoanIdOrderByAccrualDateAsc(loan.getId());
        assertThat(accrualsBefore).hasSize(1);
        assertThat(accrualsBefore.get(0).getAmount()).isEqualByComparingTo("333");

        var replay = risk.runDailyRisk(due.plusDays(10)); // CA-COL-02

        assertThat(replay.executed()).isFalse();
        assertThat(penalty(loan.getId())).isEqualByComparingTo(penalty);
        assertThat(penaltyAccruals(loan.getId())).isEqualTo(penaltyEntries);
        assertThat(accruals.findByLoanIdOrderByAccrualDateAsc(loan.getId()))
                .hasSameSizeAs(accrualsBefore);
    }

    // ── F-L7 : prélèvement automatique ──────────────────────────────

    @Test
    void collectionFollowsAttemptPlanAndSkipsWhilePending() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        UUID loanId = loan.getId();
        LocalDate due = installments.findByLoanIdOrderByNumberAsc(loanId).get(0).getDueDate();
        BigDecimal before = installments.findByLoanIdOrderByNumberAsc(loanId).get(0).totalRemaining();

        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.BUSINESS_409;
        gateway.businessCode = "INSUFFICIENT_FUNDS";
        var j0 = collection.runDailyCollection(due);
        assertThat(j0.attempted()).isEqualTo(1);
        assertThat(j0.succeeded()).isZero();
        assertThat(attempts.findByLoanIdOrderByCreatedAtAsc(loanId))
                .extracting(a -> a.getResult().name()).containsExactly("INSUFFICIENT_FUNDS");
        assertThat(installments.findByLoanIdOrderByNumberAsc(loanId).get(0).totalRemaining())
                .isEqualByComparingTo(before);

        // Rejouer la même journée ne crée pas de seconde tentative.
        assertThat(collection.runDailyCollection(due).executed()).isFalse();
        assertThat(attempts.findByLoanIdOrderByCreatedAtAsc(loanId)).hasSize(1);

        // J+1 : refus définitif différent (compte bloqué).
        gateway.businessCode = "ACCOUNT_NOT_ACTIVE";
        collection.runDailyCollection(due.plusDays(1));
        assertThat(lastAttemptResult(loanId)).isEqualTo("ACCOUNT_BLOCKED");

        // J+3 : panne technique → paiement PENDING, rattrapable.
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.UNAVAILABLE;
        collection.runDailyCollection(due.plusDays(3));
        assertThat(lastAttemptResult(loanId)).isEqualTo("TECHNICAL_ERROR");

        // J+7 : on ne prélève plus tant qu'un paiement est en attente de reprise.
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.SUCCESS;
        var j7 = collection.runDailyCollection(due.plusDays(7));
        assertThat(j7.attempted()).isZero();
        assertThat(attempts.findByLoanIdOrderByCreatedAtAsc(loanId)).hasSize(3);

        // La reprise finalise le paiement PENDING sans second débit.
        repaymentService.recoverPendingPayments();
        assertThat(installments.findByLoanIdOrderByNumberAsc(loanId).get(0).totalRemaining())
                .isLessThan(before);
    }

    // ── F-L10 : rapports ────────────────────────────────────────────

    @Test
    void reportsMatchHandComputedValues() throws Exception {
        makeActive(approvedLoan(customer()), "1000000", 0, "PERFORMING", LoanStatus.ACTIVE);
        makeActive(approvedLoan(customer()), "500000", 45, "SUBSTANDARD", LoanStatus.ACTIVE);
        makeActive(approvedLoan(customer()), "300000", 100, "LOSS", LoanStatus.DEFAULTED);

        var portfolio = reporting.portfolio();
        // CA-RPT-01 : encours 1 800 000 ; PAR30 =(500k+300k)/1,8M ; PAR90 = 300k/1,8M.
        assertThat(portfolio.totalOutstanding()).isEqualByComparingTo("1800000");
        assertThat(portfolio.activeLoans()).isEqualTo(2);
        assertThat(portfolio.defaultedLoans()).isEqualTo(1);
        assertThat(portfolio.par30()).isEqualByComparingTo("0.444444");
        assertThat(portfolio.par90()).isEqualByComparingTo("0.166667");
        assertThat(portfolio.outstandingByProduct()).containsEntry("PERSO-STD",
                portfolio.totalOutstanding());

        Map<String, BigDecimal> aging = reporting.aging().stream()
                .collect(Collectors.toMap(AgingBucket::bucket, AgingBucket::outstanding));
        assertThat(aging.get("0")).isEqualByComparingTo("1000000");
        assertThat(aging.get("31-60")).isEqualByComparingTo("500000");
        assertThat(aging.get(">90")).isEqualByComparingTo("300000");
        assertThat(aging.get("1-30")).isEqualByComparingTo("0");

        var provisioning = reporting.provisioning();
        Map<String, ProvisioningLine> lines = provisioning.lines().stream()
                .collect(Collectors.toMap(ProvisioningLine::riskClass, l -> l));
        assertThat(lines.get("PERFORMING").provision()).isEqualByComparingTo("10000.00");
        assertThat(lines.get("SUBSTANDARD").provision()).isEqualByComparingTo("125000.00");
        assertThat(lines.get("LOSS").provision()).isEqualByComparingTo("300000.00");
        assertThat(provisioning.totalProvisions()).isEqualByComparingTo("435000.00");

        LocalDate snapshotDate = LocalDate.of(2026, 1, 15);
        RiskSnapshot snapshot = reporting.takeSnapshot(snapshotDate);
        assertThat(snapshot.getTotalOutstanding()).isEqualByComparingTo("1800000");
        assertThat(snapshot.getPar30()).isEqualByComparingTo("0.444444");
        assertThat(snapshot.getProvisions()).isEqualByComparingTo("435000.00");
        // Rejouer le même jour rend l'instantané existant (UNIQUE date).
        assertThat(reporting.takeSnapshot(snapshotDate).getId()).isEqualTo(snapshot.getId());
    }

    @Test
    void cashflowForecastSumsFutureInstallmentsByMonth() throws Exception {
        Customer c = customer();
        activeLoan(c);

        var forecast = reporting.cashflowForecast(13);

        assertThat(forecast).hasSize(13);
        BigDecimal principal = forecast.stream().map(m -> m.principal())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal interest = forecast.stream().map(m -> m.interest())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Échéancier complet du produit testé (1M, 12 %, 12 mois) : capital
        // exactement remboursé et Σ intérêts = 66 186 (CA-SIM-01, FORMULES.md).
        assertThat(principal).isEqualByComparingTo("1000000");
        assertThat(interest).isEqualByComparingTo("66186");
    }

    @Test
    void reportEndpointsEnforceRoleMatrix() throws Exception {
        mockMvc.perform(get("/api/v1/reports/portfolio")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CREDIT_MANAGER")))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/reports/portfolio")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CUSTOMER")))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanTriggerIdempotentJobs() throws Exception {
        String admin = bearer(UUID.randomUUID(), "ADMIN");
        LocalDate day = LocalDate.of(2026, 2, 2);
        mockMvc.perform(post("/api/v1/admin/jobs/snapshot/run?date=" + day)
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executed").value(true));
        mockMvc.perform(post("/api/v1/admin/jobs/snapshot/run?date=" + day)
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executed").value(false));
    }

    // ── Outils ──────────────────────────────────────────────────────

    private void makeActive(Loan loan, String outstanding, int dpd, String riskClass,
                            LoanStatus status) {
        loan.setStatus(status);
        loan.setOutstandingPrincipal(new BigDecimal(outstanding));
        loan.setDaysPastDue(dpd);
        loan.setRiskClass(riskClass);
        loans.save(loan);
    }

    private void assertClass(UUID loanId, int dpd, String riskClass, LoanStatus status) {
        Loan loan = loans.findById(loanId).orElseThrow();
        assertThat(loan.getDaysPastDue()).isEqualTo(dpd);
        assertThat(loan.getRiskClass()).isEqualTo(riskClass);
        assertThat(loan.getStatus()).isEqualTo(status);
    }

    private BigDecimal penalty(UUID loanId) {
        return installments.findByLoanIdOrderByNumberAsc(loanId).get(0).getPenaltyDue();
    }

    private long penaltyAccruals(UUID loanId) {
        return ledger.findByLoanIdOrderByIdAsc(loanId).stream()
                .filter(e -> e.getEntryType() == LoanLedgerEntry.EntryType.PENALTY_ACCRUAL)
                .count();
    }

    private String lastAttemptResult(UUID loanId) {
        var all = attempts.findByLoanIdOrderByCreatedAtAsc(loanId);
        return all.get(all.size() - 1).getResult().name();
    }
}
