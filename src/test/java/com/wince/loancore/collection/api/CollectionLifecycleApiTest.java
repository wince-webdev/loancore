package com.wince.loancore.collection.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.wince.loancore.TestcontainersConfiguration;
import com.wince.loancore.admin.infrastructure.SystemParamRepository;
import com.wince.loancore.application.api.FakeCoreBankingGatewayConfig;
import com.wince.loancore.batch.infrastructure.JobRunRepository;
import com.wince.loancore.collection.application.CollectionTaskService;
import com.wince.loancore.collection.domain.CollectionTask;
import com.wince.loancore.collection.infrastructure.CollectionTaskRepository;
import com.wince.loancore.compliance.infrastructure.AuditLogRepository;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.notification.application.NotificationDispatcher;
import com.wince.loancore.notification.domain.OutboxEvent;
import com.wince.loancore.notification.infrastructure.OutboxEventRepository;
import com.wince.loancore.repayment.application.CollectionService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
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
 * L7 / F-L8 : relances outbox (RG-COL-04), tâches assignées équitablement et
 * promesses de paiement (RG-COL-05), passage en perte (RG-COL-06), droits de
 * la matrice et rejeu des batchs (RG-COL-07).
 */
@Import({TestcontainersConfiguration.class, FakeCoreBankingGatewayConfig.class})
@SpringBootTest
@AutoConfigureMockMvc
class CollectionLifecycleApiTest {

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
    private CollectionTaskRepository tasks;

    @Autowired
    private OutboxEventRepository outbox;

    @Autowired
    private AuditLogRepository auditLogs;

    @Autowired
    private SystemParamRepository systemParams;

    @Autowired
    private JobRunRepository jobRuns;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CollectionTaskService taskService;

    @Autowired
    private CollectionService collection;

    @Autowired
    private NotificationDispatcher dispatcher;

    @Value("${loancore.security.jwt-secret}")
    private String secret;

    private final FakeCoreBankingGatewayConfig.FakeGateway gateway =
            FakeCoreBankingGatewayConfig.GATEWAY;

    @BeforeEach
    void clean() {
        gateway.reset();
        jdbc.execute("TRUNCATE TABLE loan, risk_snapshot, outbox_event CASCADE");
        jobRuns.deleteAll();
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

    private LocalDate firstDueDate(Loan loan) {
        return installments.findByLoanIdOrderByNumberAsc(loan.getId()).get(0).getDueDate();
    }

    private void collectorPool(UUID... collectors) {
        var param = systemParams.findById("collector_pool").orElseThrow();
        param.setValue(java.util.Arrays.stream(collectors).map(UUID::toString)
                .collect(Collectors.joining(",")));
        systemParams.save(param);
    }

    private Set<String> outboxEventTypes() {
        return outbox.findAll().stream().map(OutboxEvent::getEventType).collect(Collectors.toSet());
    }

    // ── Tests ───────────────────────────────────────────────────────

    @Test
    void tasksAreCreatedAtJ1AndAssignedFairly() throws Exception {
        UUID collectorA = UUID.randomUUID();
        UUID collectorB = UUID.randomUUID();
        collectorPool(collectorA, collectorB);
        Loan first = activeLoan(customer());
        Loan second = activeLoan(customer());
        LocalDate day = firstDueDate(first).plusDays(1);

        var run = taskService.runDailyTasks(day);

        assertThat(run.executed()).isTrue();
        assertThat(run.tasksCreated()).isEqualTo(2);
        List<CollectionTask> open = tasks.findByStatusNotOrderByCreatedAtAsc(CollectionTask.Status.DONE);
        assertThat(open).hasSize(2);
        assertThat(open).extracting(CollectionTask::getAssignedTo)
                .containsExactlyInAnyOrder(collectorA, collectorB);

        // Rejeu de la même journée : aucune deuxième tâche (RG-COL-07).
        assertThat(taskService.runDailyTasks(day).executed()).isFalse();
        assertThat(tasks.findAll()).hasSize(2);
    }

    @Test
    void promiseToPayIsReopenedWhenBroken() throws Exception {
        collectorPool(UUID.randomUUID());
        Loan loan = activeLoan(customer());
        LocalDate due = firstDueDate(loan);
        taskService.runDailyTasks(due.plusDays(1));
        CollectionTask task = tasks.findByLoanIdOrderByCreatedAtAsc(loan.getId()).get(0);

        String manager = bearer(UUID.randomUUID(), "CREDIT_MANAGER");
        mockMvc.perform(patch("/api/v1/collections/tasks/" + task.getId())
                        .header(HttpHeaders.AUTHORIZATION, manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status":"PROMISE_TO_PAY","promiseDate":"%s","notes":"client joint"}
                                """.formatted(due.plusDays(5))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROMISE_TO_PAY"));

        // Avant la date de promesse : rien ne bouge.
        taskService.runDailyTasks(due.plusDays(4));
        assertThat(tasks.findById(task.getId()).orElseThrow().getStatus())
                .isEqualTo(CollectionTask.Status.PROMISE_TO_PAY);

        // Après la promesse non tenue : réouverture automatique + notification.
        taskService.runDailyTasks(due.plusDays(6));
        CollectionTask reopened = tasks.findById(task.getId()).orElseThrow();
        assertThat(reopened.getStatus()).isEqualTo(CollectionTask.Status.OPEN);
        assertThat(reopened.getNotes()).contains("non tenue");
        assertThat(outboxEventTypes()).contains("COLLECTION_PROMISE_BROKEN");
    }

    @Test
    void taskIsClosedAfterFullRegularization() throws Exception {
        collectorPool(UUID.randomUUID());
        Customer c = customer();
        Loan loan = activeLoan(c);
        LocalDate due = firstDueDate(loan);
        taskService.runDailyTasks(due.plusDays(1));
        CollectionTask task = tasks.findByLoanIdOrderByCreatedAtAsc(loan.getId()).get(0);

        BigDecimal overdue = installments.findByLoanIdOrderByNumberAsc(loan.getId())
                .get(0).totalRemaining();
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/repayments")
                        .header(HttpHeaders.AUTHORIZATION, bearer(c.id(), "CUSTOMER"))
                        .header("Idempotency-Key", "regularize-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": " + overdue.toPlainString() + "}"))
                .andExpect(status().isOk());

        taskService.runDailyTasks(due.plusDays(2));
        CollectionTask closed = tasks.findById(task.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(CollectionTask.Status.DONE);
        assertThat(closed.getClosedAt()).isNotNull();
    }

    @Test
    void remindersFollowCalendarAndAreDeduplicated() throws Exception {
        Loan loan = activeLoan(customer());
        LocalDate due = firstDueDate(loan);

        taskService.runDailyTasks(due.minusDays(3)); // J-3
        assertThat(outboxEventTypes()).contains("COLLECTION_REMINDER_J_MINUS_3");
        // Rejeu : pas de doublon (job_run + déduplication outbox).
        taskService.runDailyTasks(due.minusDays(3));
        assertThat(outbox.findAll().stream()
                .filter(e -> e.getEventType().equals("COLLECTION_REMINDER_J_MINUS_3")).count())
                .isEqualTo(1);

        // J0 : échec de prélèvement enregistré le matin même.
        gateway.postingMode = FakeCoreBankingGatewayConfig.FakeGateway.PostingMode.BUSINESS_409;
        gateway.businessCode = "INSUFFICIENT_FUNDS";
        collection.runDailyCollection(due);
        taskService.runDailyTasks(due);            // J0 échec
        taskService.runDailyTasks(due.plusDays(1)); // J+1
        taskService.runDailyTasks(due.plusDays(7)); // J+7
        taskService.runDailyTasks(due.plusDays(30));// J+30

        assertThat(outboxEventTypes()).contains(
                "COLLECTION_DEBIT_FAILED", "COLLECTION_OVERDUE_J1",
                "COLLECTION_NOTICE_J7", "COLLECTION_DEFAULT_NOTICE_J30");
        // Messages en français dans le payload.
        assertThat(outbox.findAll()).anyMatch(e -> e.getPayload().contains("échéance"));
    }

    @Test
    void writeOffRequiresReasonAndClosesEverything() throws Exception {
        collectorPool(UUID.randomUUID());
        Loan loan = activeLoan(customer());
        taskService.runDailyTasks(firstDueDate(loan).plusDays(1));
        String manager = bearer(UUID.randomUUID(), "CREDIT_MANAGER");

        // Motif obligatoire.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/write-off")
                        .header(HttpHeaders.AUTHORIZATION, manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \" \"}"))
                .andExpect(status().isBadRequest());

        // Rôle COLLECTOR interdit.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/write-off")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "COLLECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"fraude\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/write-off")
                        .header(HttpHeaders.AUTHORIZATION, manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"insolvabilité avérée\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WRITTEN_OFF"))
                .andExpect(jsonPath("$.outstandingPrincipal").value(0));

        assertThat(ledger.findByLoanIdOrderByIdAsc(loan.getId()))
                .extracting(LoanLedgerEntry::getEntryType)
                .contains(LoanLedgerEntry.EntryType.WRITE_OFF);
        assertThat(tasks.findByLoanIdOrderByCreatedAtAsc(loan.getId()))
                .allMatch(t -> t.getStatus() == CollectionTask.Status.DONE);
        assertThat(auditLogs.findAll()).extracting(a -> a.getAction()).contains("LOAN_WRITTEN_OFF");
        assertThat(outboxEventTypes()).contains("LOAN_WRITTEN_OFF");

        // Déjà passé en perte : conflit.
        mockMvc.perform(post("/api/v1/loans/" + loan.getId() + "/write-off")
                        .header(HttpHeaders.AUTHORIZATION, manager)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"doublon\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void collectorSeesAndEditsOnlyOwnTasks() throws Exception {
        UUID collectorA = UUID.randomUUID();
        UUID collectorB = UUID.randomUUID();
        collectorPool(collectorA, collectorB);
        Loan loan = activeLoan(customer());
        Loan other = activeLoan(customer());
        taskService.runDailyTasks(firstDueDate(loan).plusDays(1)); // les deux prêts d'un coup

        List<CollectionTask> all = tasks.findAll();
        CollectionTask taskOfA = all.stream().filter(t -> collectorA.equals(t.getAssignedTo()))
                .findFirst().orElseThrow();
        CollectionTask taskOfB = all.stream().filter(t -> collectorB.equals(t.getAssignedTo()))
                .findFirst().orElseThrow();

        assertThat(mockMvc.perform(get("/api/v1/collections/tasks")
                        .header(HttpHeaders.AUTHORIZATION, bearer(collectorA, "COLLECTOR")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
                .contains(taskOfA.getId().toString())
                .doesNotContain(taskOfB.getId().toString());

        mockMvc.perform(get("/api/v1/collections/tasks")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "CUSTOMER")))
                .andExpect(status().isForbidden());

        // Un COLLECTOR ne modifie pas la tâche d'un autre : 404.
        mockMvc.perform(patch("/api/v1/collections/tasks/" + taskOfA.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(collectorB, "COLLECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"intrusion\"}"))
                .andExpect(status().isNotFound());

        // Réassignation réservée au CREDIT_MANAGER.
        mockMvc.perform(patch("/api/v1/collections/tasks/" + taskOfA.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(collectorA, "COLLECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assignedTo\":\"" + collectorB + "\"}"))
                .andExpect(status().isForbidden());

        // Le COLLECTOR peut annoter sa propre tâche.
        mockMvc.perform(patch("/api/v1/collections/tasks/" + taskOfA.getId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(collectorA, "COLLECTOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"client rappelé\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes").value("client rappelé"));
    }

    @Test
    void dispatcherDeliversNotificationsToFile() throws Exception {
        OutboxEvent event = new OutboxEvent();
        event.setAggregateType("Test");
        event.setAggregateId(UUID.randomUUID());
        event.setEventType("TEST_NOTIFICATION");
        event.setPayload("{\"message\":\"bonjour-portefeuille\"}");
        event.setStatus(OutboxEvent.Status.PENDING);
        outbox.save(event);

        dispatcher.dispatch();

        assertThat(outbox.findById(event.getId()).orElseThrow().getStatus())
                .isEqualTo(OutboxEvent.Status.SENT);
        assertThat(Files.readString(Path.of("target/test-notifications/outbox.log")))
                .contains("bonjour-portefeuille");
    }
}
