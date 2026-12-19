package com.wince.loancore.repayment.application;

import com.wince.loancore.compliance.application.AmlMonitoringService;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.contract.application.LoanCertificateService;
import com.wince.loancore.integration.domain.CoreBankingBusinessException;
import com.wince.loancore.integration.domain.CoreBankingGateway;
import com.wince.loancore.loan.application.LoanService;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.notification.application.NotificationService;
import com.wince.loancore.repayment.domain.AllocationPlan;
import com.wince.loancore.repayment.domain.AllocationPlanner;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentChannel;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.shared.infrastructure.LoanLockRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Remboursements et allocation (F-L7) :
 * <ol>
 *   <li><strong>transaction courte</strong> : verrou pessimiste sur le prêt,
 *       contrôle d'idempotence, calcul du plan d'allocation, paiement
 *       {@code PENDING} enregistré ;</li>
 *   <li><strong>hors transaction</strong> : posting FinCore
 *       {@code LOAN_REPAYMENT} avec une clé déterministe ;</li>
 *   <li><strong>transaction courte</strong> : application du plan aux
 *       échéances, écritures du sous-grand-livre, clôture éventuelle.</li>
 * </ol>
 * RG-INT-04 (jamais d'HTTP dans une transaction), RG-REP-07 (verrou),
 * RG-REP-08 (FinCore avant l'allocation, rejeu sans second débit).
 */
@Service
public class RepaymentService {

    private static final Logger log = LoggerFactory.getLogger(RepaymentService.class);

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final LoanLedgerEntryRepository ledger;
    private final PaymentRepository payments;
    private final CoreBankingGateway coreBanking;
    private final AuditWriter audit;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final LoanLockRegistry locks;
    private final ObjectMapper json;
    private final LoanCertificateService certificates;
    private final NotificationService notifications;
    private final AmlMonitoringService aml;

    public RepaymentService(LoanRepository loans,
                            RepaymentInstallmentRepository installments,
                            LoanLedgerEntryRepository ledger,
                            PaymentRepository payments,
                            CoreBankingGateway coreBanking,
                            AuditWriter audit,
                            Clock clock,
                            PlatformTransactionManager transactionManager,
                            LoanLockRegistry locks,
                            ObjectMapper json,
                            LoanCertificateService certificates,
                            NotificationService notifications,
                            AmlMonitoringService aml) {
        this.loans = loans;
        this.installments = installments;
        this.ledger = ledger;
        this.payments = payments;
        this.coreBanking = coreBanking;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
        this.locks = locks;
        this.json = json;
        this.certificates = certificates;
        this.notifications = notifications;
        this.aml = aml;
    }

    // ── Remboursement manuel (RG-REP-01) ──────────────────────────────

    /** POST /loans/{id}/repayments : remboursement manuel idempotent. */
    public RepaymentResult repay(UUID actorId, String actorRole, UUID loanId,
                                 BigDecimal amount, String idempotencyKey) {
        return execute(actorId, actorRole, loanId, amount, idempotencyKey, PaymentChannel.MANUAL);
    }

    /** Prélèvement automatique : même protocole, canal AUTO_DEBIT, sans acteur. */
    public RepaymentResult chargeAutomatic(UUID loanId, BigDecimal amount, String idempotencyKey) {
        return execute(null, "SYSTEM", loanId, amount, idempotencyKey, PaymentChannel.AUTO_DEBIT);
    }

    /** Remboursement anticipé partiel : même protocole, canal EARLY_REPAYMENT (RG-EAR-03). */
    public RepaymentResult repayEarly(UUID actorId, String actorRole, UUID loanId,
                                      BigDecimal amount, String idempotencyKey) {
        return execute(actorId, actorRole, loanId, amount, idempotencyKey,
                PaymentChannel.EARLY_REPAYMENT);
    }

    private RepaymentResult execute(UUID actorId, String actorRole, UUID loanId,
                                    BigDecimal amount, String idempotencyKey, PaymentChannel channel) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new LoanCoreException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "En-tête Idempotency-Key obligatoire pour un remboursement (RG-REP-01).");
        }
        Lock lock = locks.lockFor(loanId);
        lock.lock();
        try {
            Prepared prepared = tx.execute(status ->
                    prepare(actorId, actorRole, loanId, amount, idempotencyKey, channel));
            if (prepared.alreadyCompleted()) {
                return RepaymentResult.of(prepared.payment(), prepared.plan());
            }
            CoreBankingGateway.PostingResult posting;
            try {
                posting = coreBanking.createPosting(
                        postingRequest(prepared.loan(), prepared.payment(), prepared.plan()),
                        fincoreKey(prepared.payment()));
            } catch (CoreBankingBusinessException business) {
                markFailed(prepared.payment().getId(), business);
                throw mapBusiness(business);
            }
            // Panne technique : le paiement reste PENDING, la reprise finalise
            // avec la même clé FinCore (aucun second débit).
            return apply(prepared.payment().getId(), posting);
        } finally {
            lock.unlock();
        }
    }

    private record Prepared(Loan loan, Payment payment, AllocationPlan plan, boolean alreadyCompleted) {
    }

    /** Transaction 1 : verrou, idempotence, plan, intention enregistrée. */
    private Prepared prepare(UUID actorId, String actorRole, UUID loanId, BigDecimal amount,
                             String idempotencyKey, PaymentChannel channel) {
        Loan loan = loans.findByIdForUpdate(loanId)
                .orElseThrow(() -> LoanService.notFound(loanId));
        if ("CUSTOMER".equals(actorRole) && !loan.getCustomerId().equals(actorId)) {
            throw LoanService.notFound(loanId); // 404, jamais 403 (§6)
        }
        if (amount == null || amount.signum() <= 0) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le montant du remboursement doit être strictement positif.");
        }
        Currency currency = Currency.valueOf(loan.getCurrency());
        if (amount.stripTrailingZeros().scale() > currency.scale()) {
            throw new LoanCoreException(ErrorCode.INVALID_AMOUNT_SCALE,
                    "La devise " + currency + " autorise au plus " + currency.scale() + " décimale(s).");
        }
        BigDecimal normalized = amount.setScale(currency.scale(), java.math.RoundingMode.UNNECESSARY);

        Payment existing = payments.findByIdempotencyKey(idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getLoanId().equals(loanId)
                    || existing.getAmount().compareTo(normalized) != 0) {
                throw new LoanCoreException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                        "Cette clé d'idempotence a déjà servi pour un autre paiement.");
            }
            if (existing.getStatus() == PaymentStatus.FAILED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Ce paiement a déjà échoué : utilisez une nouvelle clé après correction.");
            }
            if (existing.getStatus() == PaymentStatus.REVERSED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Ce paiement a été contre-passé : utilisez une nouvelle clé.");
            }
            AllocationPlan plan = decode(existing.getAllocation());
            return new Prepared(loan, existing, plan, existing.getStatus() == PaymentStatus.COMPLETED);
        }

        if (loan.getStatus() != LoanStatus.ACTIVE && loan.getStatus() != LoanStatus.DEFAULTED) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Remboursement impossible : le prêt est " + loan.getStatus() + ".");
        }
        List<RepaymentInstallment> schedule = installments.findByLoanIdOrderByNumberAsc(loanId);
        if (schedule.isEmpty()) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Aucun échéancier : le prêt n'a pas été décaissé.");
        }
        BigDecimal remainingDue = schedule.stream().map(RepaymentInstallment::totalRemaining)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (normalized.compareTo(remainingDue) > 0) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Montant supérieur au restant dû (" + remainingDue.toPlainString()
                            + ") : remboursement anticipé non supporté en L6.");
        }
        AllocationPlan plan = AllocationPlanner.plan(schedule, normalized);

        Payment payment = new Payment();
        payment.setLoanId(loanId);
        payment.setIdempotencyKey(idempotencyKey);
        payment.setAmount(normalized);
        payment.setChannel(channel);
        payment.setStatus(PaymentStatus.PENDING);
        payment.setAllocation(json.writeValueAsString(plan));
        payment.setPaidBy(actorId);
        payment.setCreatedAt(clock.instant());
        payments.saveAndFlush(payment);
        return new Prepared(loan, payment, plan, false);
    }

    // ── Posting FinCore (RG-REP-01) ───────────────────────────────────

    private CoreBankingGateway.PostingRequest postingRequest(Loan loan, Payment payment,
                                                             AllocationPlan plan) {
        List<CoreBankingGateway.PostingEntry> entries = new ArrayList<>();
        entries.add(CoreBankingGateway.PostingEntry.debitAccount(
                loan.getRepaymentAccountId(), plan.total(), loan.getCurrency()));
        if (plan.principalTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_PORTFOLIO", plan.principalTotal(), loan.getCurrency()));
        }
        if (plan.interestTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_INTEREST_INCOME", plan.interestTotal(), loan.getCurrency()));
        }
        if (plan.penaltyTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_PENALTY_INCOME", plan.penaltyTotal(), loan.getCurrency()));
        }
        if (plan.insuranceTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_INSURANCE_PAYABLE", plan.insuranceTotal(), loan.getCurrency()));
        }
        return new CoreBankingGateway.PostingRequest("LOAN_REPAYMENT",
                externalReference(loan, payment),
                "Remboursement prêt " + loan.getLoanNumber(), entries);
    }

    private static String externalReference(Loan loan, Payment payment) {
        return loan.getLoanNumber() + ":REP:" + payment.getId();
    }

    /** Clé FinCore déterministe et courte (≤ 64) : un rejeu ne débite jamais deux fois. */
    private static String fincoreKey(Payment payment) {
        return "lc-rep-" + payment.getId();
    }

    private LoanCoreException mapBusiness(CoreBankingBusinessException business) {
        String code = business.coreCode() == null ? "" : business.coreCode();
        if (code.contains("INSUFFICIENT_FUNDS")) {
            return new LoanCoreException(ErrorCode.INSUFFICIENT_FUNDS,
                    "Solde insuffisant sur le compte de remboursement (refus FinCore).");
        }
        return new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                "FinCore a refusé le remboursement (" + code + ").");
    }

    private void markFailed(UUID paymentId, CoreBankingBusinessException business) {
        tx.execute(status -> {
            Payment payment = payments.findById(paymentId).orElseThrow();
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason(business.coreCode());
            payments.save(payment);
            audit.write("PAYMENT_FAILED", payment.getPaidBy(), "CUSTOMER", "Payment", paymentId,
                    "{\"coreCode\":\"" + business.coreCode() + "\",\"httpStatus\":"
                            + business.httpStatus() + "}");
            return null;
        });
    }

    // ── Transaction 2 : allocation locale (RG-REP-02/05/06) ───────────

    private RepaymentResult apply(UUID paymentId, CoreBankingGateway.PostingResult posting) {
        return tx.execute(status -> {
            Payment payment = payments.findById(paymentId).orElseThrow();
            AllocationPlan plan = decode(payment.getAllocation());
            if (payment.getStatus() == PaymentStatus.COMPLETED) {
                return RepaymentResult.of(payment, plan); // rejeu concurrent
            }
            Loan loan = loans.findByIdForUpdate(payment.getLoanId()).orElseThrow();
            List<RepaymentInstallment> schedule =
                    installments.findByLoanIdOrderByNumberAsc(loan.getId());
            Map<UUID, RepaymentInstallment> byId = schedule.stream()
                    .collect(Collectors.toMap(RepaymentInstallment::getId, Function.identity()));

            BigDecimal balance = loan.getOutstandingPrincipal();
            Instant now = clock.instant();
            for (AllocationPlan.Line line : plan.lines()) {
                RepaymentInstallment inst = byId.get(line.installmentId());
                if (inst == null) {
                    throw new LoanCoreException(ErrorCode.LEDGER_INCONSISTENT,
                            "Échéance du plan introuvable : " + line.installmentId());
                }
                BigDecimal penalty = line.penalty().min(inst.remainingPenalty());
                BigDecimal insurance = line.insurance().min(inst.remainingInsurance());
                BigDecimal interest = line.interest().min(inst.remainingInterest());
                BigDecimal principal = line.principal().min(inst.remainingPrincipal());
                inst.setPenaltyPaid(inst.getPenaltyPaid().add(penalty));
                inst.setInsurancePaid(inst.getInsurancePaid().add(insurance));
                inst.setInterestPaid(inst.getInterestPaid().add(interest));
                inst.setPrincipalPaid(inst.getPrincipalPaid().add(principal));

                if (principal.signum() > 0) {
                    balance = balance.subtract(principal);
                    ledgerEntry(loan, inst, LoanLedgerEntry.EntryType.PRINCIPAL_PAYMENT,
                            principal, balance, posting);
                }
                if (interest.signum() > 0) {
                    ledgerEntry(loan, inst, LoanLedgerEntry.EntryType.INTEREST_PAYMENT,
                            interest, balance, posting);
                }
                if (insurance.signum() > 0) {
                    ledgerEntry(loan, inst, LoanLedgerEntry.EntryType.INSURANCE_PAYMENT,
                            insurance, balance, posting);
                }
                if (penalty.signum() > 0) {
                    ledgerEntry(loan, inst, LoanLedgerEntry.EntryType.PENALTY_PAYMENT,
                            penalty, balance, posting);
                }
                if (inst.isFullyPaid()) {
                    inst.setStatus(RepaymentInstallment.Status.PAID);
                    if (inst.getPaidAt() == null) {
                        inst.setPaidAt(now);
                    }
                } else {
                    inst.setStatus(RepaymentInstallment.Status.PARTIALLY_PAID);
                }
            }

            // RG-REP-05 : le capital restant est DÉRIVÉ du sous-grand-livre.
            BigDecimal principalPaid = schedule.stream().map(RepaymentInstallment::getPrincipalPaid)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            loan.setOutstandingPrincipal(loan.getPrincipal().subtract(principalPaid));
            loan.setDaysPastDue(0);
            if (schedule.stream().allMatch(RepaymentInstallment::isFullyPaid)) {
                closeLoan(loan, schedule, now);
            }
            loans.save(loan);

            payment.setStatus(PaymentStatus.COMPLETED);
            payment.setFincorePostingId(posting.postingId());
            payment.setCompletedAt(now);
            payments.save(payment);
            audit.write("PAYMENT_RECEIVED", payment.getPaidBy(), "CUSTOMER", "Payment", paymentId,
                    "{\"loanId\":\"" + loan.getId() + "\",\"amount\":" + payment.getAmount().toPlainString()
                            + ",\"postingId\":\"" + posting.postingId() + "\"}");
            aml.afterPayment(loan, payment); // RG-AML-01, même transaction
            return RepaymentResult.of(payment, plan);
        });
    }

    private void ledgerEntry(Loan loan, RepaymentInstallment inst, LoanLedgerEntry.EntryType type,
                             BigDecimal amount, BigDecimal balanceAfter,
                             CoreBankingGateway.PostingResult posting) {
        LoanLedgerEntry entry = new LoanLedgerEntry();
        entry.setLoanId(loan.getId());
        entry.setInstallmentId(inst.getId());
        entry.setEntryType(type);
        entry.setDirection(LoanLedgerEntry.Direction.CREDIT);
        entry.setAmount(amount);
        entry.setBalancePrincipalAfter(balanceAfter.max(BigDecimal.ZERO));
        entry.setFincorePostingId(posting.postingId());
        entry.setExternalReference(posting.externalReference());
        entry.setCreatedAt(clock.instant());
        ledger.save(entry);
    }

    /** RG-REP-06 : dernière échéance soldée ⇒ CLOSED + certificat de solde PDF. */
    private void closeLoan(Loan loan, List<RepaymentInstallment> schedule, Instant now) {
        loan.setStatus(LoanStatus.CLOSED);
        loan.setClosedAt(now);
        loan.setDaysPastDue(0);
        loan.setRiskClass("PERFORMING");
        certificates.issue(loan, schedule);
        notifications.loanSettled(loan);
        audit.write("LOAN_CLOSED", null, "SYSTEM", "Loan", loan.getId(),
                "{\"loanNumber\":\"" + loan.getLoanNumber() + "\"}");
    }

    // ── Reprise des paiements PENDING (RG-INT-05) ─────────────────────

    @Scheduled(fixedDelay = 60_000)
    public void scheduledPaymentRecovery() {
        recoverPendingPayments();
    }

    /**
     * Rattrape les paiements restés {@code PENDING} : si FinCore possède déjà
     * le posting, on finalise ; sinon on rejoue avec la même clé avant de
     * finaliser. Jamais de second débit, jamais de double allocation.
     */
    public int recoverPendingPayments() {
        int recovered = 0;
        for (Payment payment : payments.findByStatus(PaymentStatus.PENDING)) {
            Lock lock = locks.lockFor(payment.getLoanId());
            lock.lock();
            try {
                Loan loan = loans.findById(payment.getLoanId()).orElse(null);
                if (loan == null) {
                    continue;
                }
                var existing = coreBanking.findPostingByExternalReference(
                        externalReference(loan, payment));
                if (existing.isPresent()) {
                    apply(payment.getId(), existing.get());
                    recovered++;
                    continue;
                }
                AllocationPlan plan = decode(payment.getAllocation());
                try {
                    var posting = coreBanking.createPosting(
                            postingRequest(loan, payment, plan), fincoreKey(payment));
                    apply(payment.getId(), posting);
                    recovered++;
                } catch (CoreBankingBusinessException business) {
                    markFailed(payment.getId(), business);
                } catch (LoanCoreException technical) {
                    log.warn("Paiement {} toujours en attente : {}", payment.getId(), technical.getMessage());
                }
            } finally {
                lock.unlock();
            }
        }
        return recovered;
    }

    // ── Lectures ──────────────────────────────────────────────────────

    public List<Payment> paymentsOf(UUID loanId) {
        return payments.findByLoanIdOrderByCreatedAtAsc(loanId);
    }

    // ── Sérialisation du plan ─────────────────────────────────────────

    private AllocationPlan decode(String allocationJson) {
        return json.readValue(allocationJson, AllocationPlan.class);
    }
}
