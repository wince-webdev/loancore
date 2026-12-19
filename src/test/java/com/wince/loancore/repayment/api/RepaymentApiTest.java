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
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.repayment.application.RepaymentService;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
 * L6 / F-L7 : remboursement manuel idempotent (RG-REP-01),
 * allocation (CA-REP-01), rejeu (CA-REP-03), concurrence (CA-REP-02),
 * reprise après timeout (RG-INT-05), clôture + certificat (RG-REP-06).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class RepaymentApiTest {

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
    private PaymentRepository payments;

    @Autowired
    private RepaymentService repaymentService;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private final FakeCoreBankingGatewayConfig.FakeGateway gateway =
            FakeCoreBankingGatewayConfig.GATEWAY;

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

    /** Dossier excellent → auto-approuvé → prêt CONTRACT_ISSUED. */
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

    /** Prêt ACTIVE (contracté puis décaissé) prêt à rembourser. */
    private Loan activeLoan(Customer c) throws Exception {
        Loan loan = approvedLoan(c);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/sign")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationCode\": \"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        // Le décaissement a déjà posté : on ne compte plus que les postings
        // de remboursement à partir d'ici.
        gateway.postingExecutions = 0;
        return loans.findById(loan.getId()).orElseThrow();
    }

    private BigDecimal totalRemaining(Loan loan) {
        return installments.findByLoanIdOrderByNumberAsc(loan.getId()).stream()
                .map(RepaymentInstallment::totalRemaining)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ── Tests ────────────────────────────────────────────────────────

    @Test
    void manualRepaymentIsAllocatedInOrderAndWrittenToLedger() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);

        String body = mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "manual-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 100000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(body).get("paymentId").asString()).isNotEmpty();

        // FinCore : un posting équilibré débitant le compte de remboursement.
        assertThat(gateway.postingExecutions).isEqualTo(1);
        var request = gateway.requestsByKey.get("lc-rep-" + objectMapper.readTree(body)
                .get("paymentId").asString());
        assertThat(request.type()).isEqualTo("LOAN_REPAYMENT");
        assertThat(request.entries().get(0).accountId()).isEqualTo(c.repaymentId().toString());
        BigDecimal debits = request.entries().stream().filter(e -> "DEBIT".equals(e.direction()))
                .map(PostingEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = request.entries().stream().filter(e -> "CREDIT".equals(e.direction()))
                .map(PostingEntry::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(debits).isEqualByComparingTo("100000");
        assertThat(credits).isEqualByComparingTo("100000");

        // Allocation : échéance 1 soldée, excédent sur l'échéance 2.
        List<RepaymentInstallment> schedule = installments.findByLoanIdOrderByNumberAsc(loan.getId());
        assertThat(schedule.get(0).isFullyPaid()).isTrue();
        assertThat(schedule.get(0).getPaidAt()).isNotNull();
        assertThat(schedule.get(1).getStatus()).isEqualTo(RepaymentInstallment.Status.PARTIALLY_PAID);

        // Sous-grand-livre : Σ écritures = montant payé, capital dérivé.
        List<LoanLedgerEntry> entries = ledger.findByLoanIdOrderByIdAsc(loan.getId()).stream()
                .filter(e -> e.getEntryType() != LoanLedgerEntry.EntryType.DISBURSEMENT).toList();
        assertThat(entries).isNotEmpty();
        assertThat(entries.stream().map(LoanLedgerEntry::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("100000");
        BigDecimal principalPaid = schedule.stream().map(RepaymentInstallment::getPrincipalPaid)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Loan reloaded = loans.findById(loan.getId()).orElseThrow();
        assertThat(reloaded.getOutstandingPrincipal())
                .isEqualByComparingTo(loan.getPrincipal().subtract(principalPaid));
    }

    @Test
    void replayingTheSameKeyDebitsOnce() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                            .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                            .header("Idempotency-Key", "replay-key")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\": 50000}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("COMPLETED"));
        }
        // CA-REP-03 : un seul débit FinCore, une seule allocation.
        assertThat(gateway.postingExecutions).isEqualTo(1);
        assertThat(payments.findByLoanIdOrderByCreatedAtAsc(loan.getId())).hasSize(1);
    }

    @Test
    void missingIdempotencyKeyIsRejected() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 10000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REQUIRED"));
        assertThat(gateway.postingExecutions).isZero();
    }

    @Test
    void overpaymentIsRejectedBeforeAnyPosting() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        BigDecimal tooMuch = totalRemaining(loan).add(BigDecimal.ONE);

        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "over-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": " + tooMuch.toPlainString() + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        assertThat(gateway.postingExecutions).isZero();
        assertThat(payments.findByLoanIdOrderByCreatedAtAsc(loan.getId())).isEmpty();
    }

    @Test
    void insufficientFundsFailsDefinitively() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.BUSINESS_409;
        gateway.businessCode = "INSUFFICIENT_FUNDS";

        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "nsf-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 20000}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));
        assertThat(payments.findByLoanIdOrderByCreatedAtAsc(loan.getId()))
                .extracting(Payment::getStatus).containsExactly(PaymentStatus.FAILED);

        // Rejouer une clé échouée est un conflit, pas un nouveau débit.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "nsf-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 20000}"))
                .andExpect(status().isConflict());
    }

    @Test
    void timeoutAfterExecutionIsRecoveredWithoutSecondDebit() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        gateway.postingMode =
                FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.TIMEOUT_AFTER_EXECUTE;

        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "timeout-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 30000}"))
                .andExpect(status().isServiceUnavailable());
        Payment pending = payments.findByLoanIdOrderByCreatedAtAsc(loan.getId()).get(0);
        assertThat(pending.getStatus()).isEqualTo(PaymentStatus.PENDING);

        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.SUCCESS;
        repaymentService.recoverPendingPayments();

        Payment recovered = payments.findById(pending.getId()).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(gateway.postingExecutions).isEqualTo(1); // jamais deux débits
        assertThat(installments.findByLoanIdOrderByNumberAsc(loan.getId()).get(0)
                .totalRemaining()).isLessThan(totalRemainingOfFirst(loan));
    }

    private BigDecimal totalRemainingOfFirst(Loan loan) {
        RepaymentInstallment first = installments.findByLoanIdOrderByNumberAsc(loan.getId()).get(0);
        return first.getPrincipalDue().add(first.getInterestDue()).add(first.getInsuranceDue());
    }

    @Test
    void fullRepaymentClosesLoanAndIssuesCertificate() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        BigDecimal total = totalRemaining(loan);

        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "final-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": " + total.toPlainString() + "}"))
                .andExpect(status().isOk());

        Loan closed = loans.findById(loan.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(com.wince.loancore.loan.domain.LoanStatus.CLOSED);
        assertThat(closed.getOutstandingPrincipal()).isEqualByComparingTo("0");
        assertThat(closed.getClosedAt()).isNotNull();

        var certificate = mockMvc.perform(get("/api/v1/loans/" + loan.getId()
                                + "/balance-certificate.pdf")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(certificate, StandardCharsets.ISO_8859_1)).startsWith("%PDF");
    }

    @Test
    void twentyConcurrentRepaymentsAreSerialized() throws Exception {
        Customer c = customer();
        Loan loan = activeLoan(c);
        int count = 20;
        BigDecimal each = new BigDecimal("10000");

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String key = "conc-" + i;
            futures.add(pool.submit(() -> {
                start.await();
                repaymentService.repay(c.id(), "CUSTOMER", loan.getId(), each, key);
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(60, TimeUnit.SECONDS); // aucune exception : tout est alloué
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        // CA-REP-02 : encours diminué exactement du total alloué, sans incohérence.
        List<Payment> completed = payments.findByLoanIdOrderByCreatedAtAsc(loan.getId());
        assertThat(completed).hasSize(count);
        assertThat(completed).allMatch(p -> p.getStatus() == PaymentStatus.COMPLETED);
        BigDecimal paidTotal = completed.stream().map(Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(paidTotal).isEqualByComparingTo(each.multiply(BigDecimal.valueOf(count)));

        List<RepaymentInstallment> schedule = installments.findByLoanIdOrderByNumberAsc(loan.getId());
        BigDecimal principalPaid = schedule.stream().map(RepaymentInstallment::getPrincipalPaid)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(loans.findById(loan.getId()).orElseThrow().getOutstandingPrincipal())
                .isEqualByComparingTo(loan.getPrincipal().subtract(principalPaid));
        for (RepaymentInstallment inst : schedule) {
            assertThat(inst.getPrincipalPaid()).isLessThanOrEqualTo(inst.getPrincipalDue());
            assertThat(inst.getInterestPaid()).isLessThanOrEqualTo(inst.getInterestDue());
            assertThat(inst.getInsurancePaid()).isLessThanOrEqualTo(inst.getInsuranceDue());
        }
        BigDecimal ledgerCredits = ledger.findByLoanIdOrderByIdAsc(loan.getId()).stream()
                .filter(e -> e.getEntryType() != LoanLedgerEntry.EntryType.DISBURSEMENT)
                .map(LoanLedgerEntry::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(ledgerCredits).isEqualByComparingTo(paidTotal);
    }
}
