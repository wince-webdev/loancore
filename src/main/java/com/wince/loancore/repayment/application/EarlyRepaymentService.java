package com.wince.loancore.repayment.application;

import com.wince.loancore.compliance.application.AmlMonitoringService;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.contract.application.LoanCertificateService;
import com.wince.loancore.integration.domain.CoreBankingBusinessException;
import com.wince.loancore.integration.domain.CoreBankingGateway;
import com.wince.loancore.loan.application.LoanService;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanLedgerEntry;
import com.wince.loancore.loan.domain.LoanReschedule;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanLedgerEntryRepository;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.LoanRescheduleRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.notification.application.NotificationService;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.repayment.domain.EarlyRepayment;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.EarlyRepaymentRepository;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.shared.infrastructure.ClockConfig;
import com.wince.loancore.shared.infrastructure.LoanLockRegistry;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.domain.SimulationTerms;
import com.wince.loancore.simulation.service.AmortizationCalculator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Remboursement anticipé et rééchelonnement (F-L9, phase L8).
 *
 * <ul>
 *   <li><strong>Devis de solde</strong> (RG-EAR-01) : capital restant +
 *       intérêts courus (base 30/360) + pénalités + indemnité plafonnée ;</li>
 *   <li><strong>Remboursement total</strong> (RG-EAR-02) : clôture, échéances
 *       futures annulées, certificat de solde ;</li>
 *   <li><strong>Remboursement partiel</strong> (RG-EAR-03) : allocation
 *       normale puis recalcul du reste en {@code REDUCE_TERM} (même
 *       mensualité, durée réduite) ou {@code REDUCE_INSTALLMENT} (même durée,
 *       mensualité réduite) ; l'historique payé est conservé ;</li>
 *   <li><strong>Rééchelonnement</strong> (RG-RES-01) : CREDIT_MANAGER, motif
 *       obligatoire, allongement et/ou nouveau taux sur un prêt en retard.</li>
 * </ul>
 */
@Service
public class EarlyRepaymentService {

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final LoanLedgerEntryRepository ledger;
    private final PaymentRepository payments;
    private final ProductRepository products;
    private final CoreBankingGateway coreBanking;
    private final AuditWriter audit;
    private final AmlMonitoringService aml;
    private final NotificationService notifications;
    private final LoanCertificateService certificates;
    private final EarlyRepaymentRepository earlyRepayments;
    private final LoanRescheduleRepository reschedules;
    private final LoanService loanService;
    private final RepaymentService repayments;
    private final LoanLockRegistry locks;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;

    public EarlyRepaymentService(LoanRepository loans, RepaymentInstallmentRepository installments,
                                 LoanLedgerEntryRepository ledger, PaymentRepository payments,
                                 ProductRepository products, CoreBankingGateway coreBanking,
                                 AuditWriter audit, AmlMonitoringService aml,
                                 NotificationService notifications,
                                 LoanCertificateService certificates,
                                 EarlyRepaymentRepository earlyRepayments,
                                 LoanRescheduleRepository reschedules, LoanService loanService,
                                 RepaymentService repayments, LoanLockRegistry locks,
                                 ObjectMapper json, Clock clock,
                                 PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.installments = installments;
        this.ledger = ledger;
        this.payments = payments;
        this.products = products;
        this.coreBanking = coreBanking;
        this.audit = audit;
        this.aml = aml;
        this.notifications = notifications;
        this.certificates = certificates;
        this.earlyRepayments = earlyRepayments;
        this.reschedules = reschedules;
        this.loanService = loanService;
        this.repayments = repayments;
        this.locks = locks;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ── Devis de solde (RG-EAR-01) ────────────────────────────────────

    public record PayoffQuote(UUID loanId, LocalDate asOfDate, BigDecimal principal,
                              BigDecimal accruedInterest, BigDecimal penalties,
                              BigDecimal earlyRepaymentIndemnity, BigDecimal total,
                              BigDecimal remainingScheduledInterest, LocalDate validUntil) {
    }

    public PayoffQuote quote(UUID actorId, String role, UUID loanId, LocalDate date) {
        Loan loan = loanService.visibleTo(actorId, role, loanId);
        return computeQuote(loan, date == null ? LocalDate.now(clock) : date);
    }

    PayoffQuote computeQuote(Loan loan, LocalDate date) {
        List<RepaymentInstallment> schedule =
                installments.findByLoanIdOrderByNumberAsc(loan.getId());
        Currency currency = Currency.valueOf(loan.getCurrency());
        BigDecimal principal = loan.getOutstandingPrincipal();
        BigDecimal penalties = schedule.stream().map(RepaymentInstallment::remainingPenalty)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal remainingInterest = schedule.stream()
                .map(RepaymentInstallment::remainingInterest)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal accrued = accruedInterest(loan, schedule, date, currency);
        BigDecimal feePercent = products.findById(loan.getProductId())
                .map(Product::getEarlyRepaymentFeePercent)
                .orElse(BigDecimal.ZERO);
        if (feePercent == null) {
            feePercent = BigDecimal.ZERO;
        }
        // Indemnité plafonnée aux intérêts restants du contrat.
        BigDecimal indemnity = principal.multiply(feePercent)
                .min(remainingInterest)
                .setScale(currency.scale(), RoundingMode.HALF_UP);
        BigDecimal total = principal.add(accrued).add(penalties).add(indemnity);
        return new PayoffQuote(loan.getId(), date, principal, accrued, penalties, indemnity,
                total, remainingInterest, date);
    }

    /**
     * Intérêts courus depuis la dernière échéance, base 30/360 :
     * {@code capital × taux annuel × jours 30/360 / 360}.
     */
    private BigDecimal accruedInterest(Loan loan, List<RepaymentInstallment> schedule,
                                       LocalDate date, Currency currency) {
        LocalDate anchor = schedule.stream()
                .map(RepaymentInstallment::getDueDate)
                .filter(d -> !d.isAfter(date))
                .max(java.util.Comparator.naturalOrder())
                .orElseGet(() -> loan.getDisbursedAt() == null ? date
                        : loan.getDisbursedAt().atZone(ClockConfig.BANKING_ZONE).toLocalDate());
        long days = Math.max(0, days360(anchor, date));
        if (days == 0) {
            return BigDecimal.ZERO.setScale(currency.scale());
        }
        return loan.getOutstandingPrincipal()
                .multiply(loan.getAnnualNominalRate())
                .multiply(BigDecimal.valueOf(days))
                .divide(BigDecimal.valueOf(360), currency.scale(), RoundingMode.HALF_UP);
    }

    /** Jours entre deux dates sur convention 30/360 (chaque mois = 30 jours). */
    static long days360(LocalDate from, LocalDate to) {
        int d1 = Math.min(from.getDayOfMonth(), 30);
        int d2 = Math.min(to.getDayOfMonth(), 30);
        return (to.getYear() - from.getYear()) * 360L
                + (to.getMonthValue() - from.getMonthValue()) * 30L + (d2 - d1);
    }

    // ── Remboursement anticipé (RG-EAR-02/03) ────────────────────────

    public record EarlyRepaymentResult(UUID paymentId, String mode, BigDecimal amount,
                                       BigDecimal totalPaid, String status) {
    }

    /** Plan d'un remboursement anticipé TOTAL, sérialisé sur le paiement. */
    public record FullEarlyPlan(BigDecimal principal, BigDecimal accruedInterest,
                                BigDecimal penalties, BigDecimal indemnity, BigDecimal total) {
    }

    private record Prepared(Loan loan, Payment payment, FullEarlyPlan plan,
                            boolean partial, BigDecimal partialAmount, String mode) {
    }

    public EarlyRepaymentResult repayEarly(UUID actorId, String role, UUID loanId,
                                           BigDecimal requestedAmount, String mode,
                                           String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new LoanCoreException(ErrorCode.IDEMPOTENCY_KEY_REQUIRED,
                    "En-tête Idempotency-Key obligatoire (RG-REP-01).");
        }
        Lock lock = locks.lockFor(loanId);
        lock.lock();
        try {
            Prepared prepared = tx.execute(status ->
                    prepare(actorId, role, loanId, requestedAmount, mode, idempotencyKey));
            if (prepared.partial()) {
                RepaymentResult paid = repayments.repayEarly(actorId, role, loanId,
                        prepared.partialAmount(), idempotencyKey);
                applyScheduleAdjustment(paid.paymentId(), loanId, prepared.mode());
                return new EarlyRepaymentResult(paid.paymentId(), prepared.mode(),
                        paid.amount(), paid.amount(), paid.status());
            }
            CoreBankingGateway.PostingResult posting;
            try {
                posting = coreBanking.createPosting(
                        fullPostingRequest(prepared.loan(), prepared.payment(), prepared.plan()),
                        fincoreKey(prepared.payment()));
            } catch (CoreBankingBusinessException business) {
                markFailed(prepared.payment().getId(), business);
                String code = business.coreCode() == null ? "" : business.coreCode();
                throw new LoanCoreException(
                        code.contains("INSUFFICIENT_FUNDS")
                                ? ErrorCode.INSUFFICIENT_FUNDS : ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "FinCore a refusé le remboursement anticipé (" + code + ").");
            }
            return finalizeFull(prepared.payment().getId(), posting, prepared.plan());
        } finally {
            lock.unlock();
        }
    }

    private Prepared prepare(UUID actorId, String role, UUID loanId, BigDecimal requestedAmount,
                             String mode, String idempotencyKey) {
        Loan loan = loans.findByIdForUpdate(loanId)
                .orElseThrow(() -> LoanService.notFound(loanId));
        if ("CUSTOMER".equals(role) && !loan.getCustomerId().equals(actorId)) {
            throw LoanService.notFound(loanId);
        }
        Currency currency = Currency.valueOf(loan.getCurrency());
        if (requestedAmount != null && requestedAmount.stripTrailingZeros().scale() > currency.scale()) {
            throw new LoanCoreException(ErrorCode.INVALID_AMOUNT_SCALE,
                    "La devise " + currency + " autorise au plus " + currency.scale() + " décimale(s).");
        }
        // Un rejeu idempotent doit répondre même si le prêt est déjà clôturé.
        Payment existing = payments.findByIdempotencyKey(idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getLoanId().equals(loanId)
                    || (requestedAmount != null
                        && existing.getAmount().compareTo(requestedAmount) != 0)) {
                throw new LoanCoreException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                        "Cette clé d'idempotence a déjà servi pour un autre paiement.");
            }
            if (existing.getStatus() == PaymentStatus.FAILED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Ce paiement a déjà échoué : utilisez une nouvelle clé.");
            }
            FullEarlyPlan stored = parseFullPlan(existing.getAllocation());
            if (stored != null) {
                return new Prepared(loan, existing, stored, false, null, "FULL");
            }
            return new Prepared(loan, existing, null, true, existing.getAmount(), mode);
        }

        if (loan.getStatus() != LoanStatus.ACTIVE && loan.getStatus() != LoanStatus.DEFAULTED) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Remboursement anticipé impossible : le prêt est " + loan.getStatus() + ".");
        }
        if (installments.findByLoanIdOrderByNumberAsc(loanId).isEmpty()) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Aucun échéancier : le prêt n'a pas été décaissé.");
        }
        PayoffQuote quote = computeQuote(loan, LocalDate.now(clock));
        if (requestedAmount == null || requestedAmount.compareTo(quote.total()) >= 0) {
            if (requestedAmount != null && requestedAmount.compareTo(quote.total()) > 0) {
                throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Montant supérieur au devis de solde (" + quote.total().toPlainString() + ").");
            }
            FullEarlyPlan plan = new FullEarlyPlan(quote.principal(), quote.accruedInterest(),
                    quote.penalties(), quote.earlyRepaymentIndemnity(), quote.total());
            Payment payment = new Payment();
            payment.setLoanId(loanId);
            payment.setIdempotencyKey(idempotencyKey);
            payment.setAmount(plan.total());
            payment.setChannel(com.wince.loancore.repayment.domain.PaymentChannel.EARLY_REPAYMENT);
            payment.setStatus(PaymentStatus.PENDING);
            payment.setAllocation(json.writeValueAsString(plan));
            payment.setPaidBy(actorId);
            payment.setCreatedAt(clock.instant());
            payments.saveAndFlush(payment);
            return new Prepared(loan, payment, plan, false, null, "FULL");
        }
        if (!"REDUCE_TERM".equals(mode) && !"REDUCE_INSTALLMENT".equals(mode)) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Un remboursement partiel exige mode=REDUCE_TERM ou REDUCE_INSTALLMENT (RG-EAR-03).");
        }
        return new Prepared(loan, null, null, true, requestedAmount, mode);
    }

    private CoreBankingGateway.PostingRequest fullPostingRequest(Loan loan, Payment payment,
                                                                 FullEarlyPlan plan) {
        List<CoreBankingGateway.PostingEntry> entries = new ArrayList<>();
        entries.add(CoreBankingGateway.PostingEntry.debitAccount(
                loan.getRepaymentAccountId(), plan.total(), loan.getCurrency()));
        if (plan.principal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_PORTFOLIO", plan.principal(), loan.getCurrency()));
        }
        if (plan.accruedInterest().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_INTEREST_INCOME", plan.accruedInterest(), loan.getCurrency()));
        }
        if (plan.penalties().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_PENALTY_INCOME", plan.penalties(), loan.getCurrency()));
        }
        if (plan.indemnity().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_FEE_INCOME", plan.indemnity(), loan.getCurrency()));
        }
        return new CoreBankingGateway.PostingRequest("LOAN_REPAYMENT",
                loan.getLoanNumber() + ":EAR:" + payment.getId(),
                "Remboursement anticipé prêt " + loan.getLoanNumber(), entries);
    }

    private EarlyRepaymentResult finalizeFull(UUID paymentId,
                                              CoreBankingGateway.PostingResult posting,
                                              FullEarlyPlan plan) {
        return tx.execute(status -> {
            Payment payment = payments.findById(paymentId).orElseThrow();
            if (payment.getStatus() == PaymentStatus.COMPLETED) {
                return new EarlyRepaymentResult(paymentId, "FULL", payment.getAmount(),
                        payment.getAmount(), "COMPLETED");
            }
            Loan loan = loans.findByIdForUpdate(payment.getLoanId()).orElseThrow();
            payment = payments.findById(paymentId).orElseThrow();
            if (payment.getStatus() == PaymentStatus.COMPLETED) {
                return new EarlyRepaymentResult(paymentId, "FULL", payment.getAmount(),
                        payment.getAmount(), "COMPLETED");
            }
            List<RepaymentInstallment> schedule =
                    installments.findByLoanIdOrderByNumberAsc(loan.getId());
            Instant now = clock.instant();
            BigDecimal balance = loan.getOutstandingPrincipal();
            for (RepaymentInstallment inst : schedule) {
                BigDecimal principal = inst.remainingPrincipal();
                BigDecimal penalty = inst.remainingPenalty();
                if (principal.signum() > 0) {
                    balance = balance.subtract(principal);
                    ledgerEntry(loan, inst, LoanLedgerEntry.EntryType.PRINCIPAL_PAYMENT,
                            principal, balance, posting);
                }
                if (penalty.signum() > 0) {
                    ledgerEntry(loan, inst, LoanLedgerEntry.EntryType.PENALTY_PAYMENT,
                            penalty, balance, posting);
                }
                // RG-EAR-02 : échéances futures annulées (intérêts non courus abandonnés).
                inst.setPrincipalPaid(inst.getPrincipalDue());
                inst.setInterestPaid(inst.getInterestDue());
                inst.setInsurancePaid(inst.getInsuranceDue());
                inst.setPenaltyPaid(inst.getPenaltyDue());
                inst.setStatus(RepaymentInstallment.Status.PAID);
                if (inst.getPaidAt() == null) {
                    inst.setPaidAt(now);
                }
            }
            if (plan.accruedInterest().signum() > 0) {
                ledgerEntry(loan, null, LoanLedgerEntry.EntryType.INTEREST_PAYMENT,
                        plan.accruedInterest(), balance, posting);
            }
            if (plan.indemnity().signum() > 0) {
                ledgerEntry(loan, null, LoanLedgerEntry.EntryType.FEE,
                        plan.indemnity(), balance, posting);
            }
            loan.setOutstandingPrincipal(BigDecimal.ZERO);
            loan.setStatus(LoanStatus.CLOSED);
            loan.setClosedAt(now);
            loan.setDaysPastDue(0);
            loan.setRiskClass("PERFORMING");
            loans.save(loan);
            certificates.issue(loan, schedule);
            notifications.loanSettled(loan);
            payment.setStatus(PaymentStatus.COMPLETED);
            payment.setFincorePostingId(posting.postingId());
            payment.setCompletedAt(now);
            payments.save(payment);
            if (earlyRepayments.findByPaymentId(paymentId).isEmpty()) {
                EarlyRepayment trace = new EarlyRepayment();
                trace.setPaymentId(paymentId);
                trace.setMode(EarlyRepayment.Mode.FULL);
                earlyRepayments.save(trace);
            }
            audit.write("EARLY_REPAYMENT_COMPLETED", payment.getPaidBy(), "CUSTOMER",
                    "Payment", paymentId,
                    "{\"loanId\":\"" + loan.getId() + "\",\"total\":" + plan.total().toPlainString() + "}");
            aml.afterFullEarlyRepayment(loan, payment); // RG-AML-002
            return new EarlyRepaymentResult(paymentId, "FULL", plan.total(), plan.total(),
                    "COMPLETED");
        });
    }

    private void ledgerEntry(Loan loan, RepaymentInstallment inst,
                             LoanLedgerEntry.EntryType type, BigDecimal amount,
                             BigDecimal balanceAfter,
                             CoreBankingGateway.PostingResult posting) {
        LoanLedgerEntry entry = new LoanLedgerEntry();
        entry.setLoanId(loan.getId());
        entry.setInstallmentId(inst == null ? null : inst.getId());
        entry.setEntryType(type);
        entry.setDirection(LoanLedgerEntry.Direction.CREDIT);
        entry.setAmount(amount);
        entry.setBalancePrincipalAfter(balanceAfter.max(BigDecimal.ZERO));
        entry.setFincorePostingId(posting.postingId());
        entry.setExternalReference(posting.externalReference());
        entry.setCreatedAt(clock.instant());
        ledger.save(entry);
    }

    private void markFailed(UUID paymentId, CoreBankingBusinessException business) {
        tx.execute(status -> {
            Payment payment = payments.findById(paymentId).orElseThrow();
            payment.setStatus(PaymentStatus.FAILED);
            payment.setFailureReason(business.coreCode());
            payments.save(payment);
            return null;
        });
    }

    // ── Recalcul d'échéancier (RG-EAR-03) ────────────────────────────

    /** Une seule fois par paiement : la ligne early_repayment est la garde. */
    private void applyScheduleAdjustment(UUID paymentId, UUID loanId, String mode) {
        tx.execute(status -> {
            if (earlyRepayments.findByPaymentId(paymentId).isPresent()) {
                return null;
            }
            Loan loan = loans.findByIdForUpdate(loanId).orElseThrow();
            List<RepaymentInstallment> open = openInstallments(loanId);
            if (!open.isEmpty()) {
                boolean reduceTerm = "REDUCE_TERM".equals(mode);
                recalculate(loan, open, reduceTerm);
            }
            EarlyRepayment trace = new EarlyRepayment();
            trace.setPaymentId(paymentId);
            trace.setMode(EarlyRepayment.Mode.valueOf(mode));
            earlyRepayments.save(trace);
            audit.write("SCHEDULE_ADJUSTED", null, "SYSTEM", "Loan", loanId,
                    "{\"mode\":\"" + mode + "\"}");
            return null;
        });
    }

    private List<RepaymentInstallment> openInstallments(UUID loanId) {
        return installments.findByLoanIdOrderByNumberAsc(loanId).stream()
                .filter(i -> i.scheduledRemaining().signum() > 0)
                .toList();
    }

    /**
     * Recalcule les échéances non soldées sur le capital restant.
     * {@code reduceTerm} : la mensualité reste la même, le nombre d'échéances
     * diminue ; sinon durée identique, mensualité réduite. Les montants déjà
     * payés sont conservés (dû = payé + nouvelle part).
     */
    private void recalculate(Loan loan, List<RepaymentInstallment> open, boolean reduceTerm) {
        Product product = products.findById(loan.getProductId()).orElseThrow();
        Currency currency = Currency.valueOf(loan.getCurrency());
        BigDecimal outstanding = loan.getOutstandingPrincipal();
        LocalDate firstDue = open.get(0).getDueDate();
        int nNew = open.size();
        if (reduceTerm) {
            BigDecimal target = open.get(0).getPrincipalDue()
                    .add(open.get(0).getInterestDue()).add(open.get(0).getInsuranceDue());
            nNew = termForPayment(loan, product, currency, outstanding, firstDue,
                    open.size(), target);
        }
        SimulationResponse simulation = AmortizationCalculator.compute(
                new SimulationTerms(outstanding, loan.getAnnualNominalRate(), nNew,
                        product.getAmortizationType(), 0, BigDecimal.ZERO,
                        product.getInsuranceAnnualPercent() == null
                                ? BigDecimal.ZERO : product.getInsuranceAnnualPercent(),
                        currency, firstDue));
        applySchedule(open, simulation);
        loan.setMaturityDate(simulation.maturityDate());
        loans.save(loan);
    }

    private int termForPayment(Loan loan, Product product, Currency currency,
                               BigDecimal outstanding, LocalDate firstDue,
                               int nMax, BigDecimal targetPayment) {
        for (int n = 1; n <= nMax; n++) {
            SimulationResponse candidate = AmortizationCalculator.compute(
                    new SimulationTerms(outstanding, loan.getAnnualNominalRate(), n,
                            product.getAmortizationType(), 0, BigDecimal.ZERO,
                            product.getInsuranceAnnualPercent() == null
                                    ? BigDecimal.ZERO : product.getInsuranceAnnualPercent(),
                            currency, firstDue));
            if (candidate.schedule().get(0).totalDue().compareTo(targetPayment) <= 0) {
                return n;
            }
        }
        return nMax;
    }

    private void applySchedule(List<RepaymentInstallment> open, SimulationResponse simulation) {
        var schedule = simulation.schedule();
        for (int k = 0; k < open.size(); k++) {
            RepaymentInstallment inst = open.get(k);
            if (k < schedule.size()) {
                var sim = schedule.get(k);
                inst.setDueDate(sim.dueDate());
                inst.setPrincipalDue(inst.getPrincipalPaid().add(sim.principalDue()));
                inst.setInterestDue(inst.getInterestPaid().add(sim.interestDue()));
                inst.setInsuranceDue(inst.getInsurancePaid().add(sim.insuranceDue()));
                if (inst.scheduledRemaining().signum() > 0
                        && inst.getStatus() == RepaymentInstallment.Status.PAID) {
                    inst.setStatus(RepaymentInstallment.Status.PARTIALLY_PAID);
                }
            } else {
                inst.setPrincipalDue(inst.getPrincipalPaid());
                inst.setInterestDue(inst.getInterestPaid());
                inst.setInsuranceDue(inst.getInsurancePaid());
            }
        }
    }

    // ── Rééchelonnement (RG-RES-01) ──────────────────────────────────

    public LoanReschedule reschedule(UUID actorId, UUID loanId, int extraMonths,
                                     BigDecimal newRate, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le motif du rééchelonnement est obligatoire (RG-RES-01).");
        }
        if (extraMonths < 1 || extraMonths > 60) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "L'allongement doit être entre 1 et 60 mois.");
        }
        return tx.execute(status -> {
            Loan loan = loans.findByIdForUpdate(loanId)
                    .orElseThrow(() -> LoanService.notFound(loanId));
            if (loan.getStatus() != LoanStatus.ACTIVE && loan.getStatus() != LoanStatus.DEFAULTED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Rééchelonnement impossible depuis le statut " + loan.getStatus() + ".");
            }
            if (loan.getDaysPastDue() <= 0) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Le rééchelonnement est réservé aux prêts en retard (RG-RES-01).");
            }
            List<RepaymentInstallment> open = openInstallments(loanId);
            if (open.isEmpty()) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Aucune échéance restante à rééchelonner.");
            }
            BigDecimal rate = newRate != null ? newRate : loan.getAnnualNominalRate();
            if (rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
                throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Le taux annuel doit être entre 0 et 1 (fraction).");
            }
            Product product = products.findById(loan.getProductId()).orElseThrow();
            Currency currency = Currency.valueOf(loan.getCurrency());
            int nNew = open.size() + extraMonths;
            SimulationResponse simulation = AmortizationCalculator.compute(
                    new SimulationTerms(loan.getOutstandingPrincipal(), rate, nNew,
                            product.getAmortizationType(), 0, BigDecimal.ZERO,
                            product.getInsuranceAnnualPercent() == null
                                    ? BigDecimal.ZERO : product.getInsuranceAnnualPercent(),
                            currency, open.get(0).getDueDate()));
            int previousTerm = open.size();
            BigDecimal previousRate = loan.getAnnualNominalRate();
            applySchedule(open, simulation);
            // Allongement : les échéances supplémentaires sont créées à la suite.
            List<RepaymentInstallment> all = installments.findByLoanIdOrderByNumberAsc(loanId);
            int nextNumber = all.stream().mapToInt(RepaymentInstallment::getNumber).max().orElse(0) + 1;
            BigDecimal zero = BigDecimal.ZERO.setScale(currency.scale());
            for (int k = open.size(); k < simulation.schedule().size(); k++) {
                var sim = simulation.schedule().get(k);
                RepaymentInstallment created = new RepaymentInstallment();
                created.setLoanId(loanId);
                created.setNumber(nextNumber++);
                created.setDueDate(sim.dueDate());
                created.setPrincipalDue(sim.principalDue());
                created.setInterestDue(sim.interestDue());
                created.setInsuranceDue(sim.insuranceDue());
                created.setFeeDue(zero);
                created.setPenaltyDue(zero);
                created.setPrincipalPaid(zero);
                created.setInterestPaid(zero);
                created.setInsurancePaid(zero);
                created.setPenaltyPaid(zero);
                created.setStatus(RepaymentInstallment.Status.PENDING);
                installments.save(created);
            }
            loan.setAnnualNominalRate(rate);
            loan.setMaturityDate(simulation.maturityDate());
            loan.setRestructured(true);
            loan.setStatus(LoanStatus.RESCHEDULED);
            loans.save(loan);
            audit.write("LOAN_RESCHEDULED", actorId, "CREDIT_MANAGER", "Loan", loanId,
                    "{\"extraMonths\":" + extraMonths + ",\"newRate\":" + rate.toPlainString()
                            + ",\"reason\":\"" + reason.replace("\"", "'") + "\"}");
            loan.setStatus(LoanStatus.ACTIVE);
            loans.save(loan);

            LoanReschedule record = new LoanReschedule();
            record.setLoanId(loanId);
            record.setReason(reason);
            record.setPreviousTermMonths(previousTerm);
            record.setNewTermMonths(nNew);
            record.setPreviousRate(previousRate);
            record.setNewRate(rate);
            record.setCreatedBy(actorId);
            return reschedules.save(record);
        });
    }

    private FullEarlyPlan parseFullPlan(String allocationJson) {
        if (allocationJson == null) {
            return null;
        }
        try {
            var node = json.readTree(allocationJson);
            if (node.has("principal") && node.has("indemnity")) {
                return json.readValue(allocationJson, FullEarlyPlan.class);
            }
        } catch (RuntimeException ex) {
            // Format d'allocation standard : ce n'est pas un plan total.
        }
        return null;
    }

    private static String fincoreKey(Payment payment) {
        return "lc-ear-" + payment.getId();
    }
}
