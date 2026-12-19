package com.wince.loancore.repayment.application;

import com.wince.loancore.compliance.application.AuditWriter;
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
import com.wince.loancore.repayment.domain.AllocationPlan;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentReversal;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import com.wince.loancore.repayment.infrastructure.PaymentReversalRepository;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.shared.infrastructure.LoanLockRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.Lock;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Contre-passation d'un paiement (matrice §6, CREDIT_MANAGER) :
 * posting FinCore compensatoire {@code LOAN_REVERSAL} puis annulation locale
 * de l'allocation (échéances et sous-grand-livre), avec le même protocole en
 * 3 temps que les autres opérations financières (RG-INT-04).
 *
 * <p>Limité aux paiements alloués normalement sur un prêt encore ouvert :
 * contre-passer un remboursement anticipé total (qui a clôturé le prêt)
 * demanderait de réouvrir le prêt - hors périmètre, refusé explicitement.</p>
 */
@Service
public class PaymentReversalService {

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final LoanLedgerEntryRepository ledger;
    private final PaymentRepository payments;
    private final PaymentReversalRepository reversals;
    private final CoreBankingGateway coreBanking;
    private final AuditWriter audit;
    private final LoanLockRegistry locks;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;

    public PaymentReversalService(LoanRepository loans, RepaymentInstallmentRepository installments,
                                  LoanLedgerEntryRepository ledger, PaymentRepository payments,
                                  PaymentReversalRepository reversals, CoreBankingGateway coreBanking,
                                  AuditWriter audit, LoanLockRegistry locks, ObjectMapper json,
                                  Clock clock, PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.installments = installments;
        this.ledger = ledger;
        this.payments = payments;
        this.reversals = reversals;
        this.coreBanking = coreBanking;
        this.audit = audit;
        this.locks = locks;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public record ReversalResult(UUID reversalId, UUID paymentId, String status,
                                 UUID fincorePostingId) {
    }

    private record Prepared(Loan loan, Payment payment, AllocationPlan plan, PaymentReversal reversal) {
    }

    public ReversalResult reverse(UUID actorId, UUID paymentId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Le motif de la contre-passation est obligatoire.");
        }
        UUID loanId = payments.findById(paymentId)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Paiement introuvable : " + paymentId))
                .getLoanId();
        Lock lock = locks.lockFor(loanId);
        lock.lock();
        try {
            Prepared prepared = tx.execute(status -> prepare(actorId, paymentId, reason));
            CoreBankingGateway.PostingResult posting;
            try {
                posting = coreBanking.createPosting(
                        reversalRequest(prepared.loan(), prepared.payment(), prepared.plan()),
                        "lc-rev-" + paymentId);
            } catch (CoreBankingBusinessException business) {
                tx.execute(status -> {
                    PaymentReversal reversal = reversals.findById(prepared.reversal().getId()).orElseThrow();
                    reversal.setStatus(PaymentReversal.Status.FAILED);
                    reversals.save(reversal);
                    return null;
                });
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "FinCore a refusé la contre-passation (" + business.coreCode() + ").");
            }
            return finalizeReversal(prepared.reversal().getId(), posting);
        } finally {
            lock.unlock();
        }
    }

    private Prepared prepare(UUID actorId, UUID paymentId, String reason) {
        Payment payment = payments.findById(paymentId)
                .orElseThrow(() -> new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND,
                        "Paiement introuvable : " + paymentId));
        Loan loan = loans.findByIdForUpdate(payment.getLoanId())
                .orElseThrow(() -> LoanService.notFound(payment.getLoanId()));
        if (payment.getStatus() != PaymentStatus.COMPLETED) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Seul un paiement COMPLETED peut être contre-passé (statut actuel : "
                            + payment.getStatus() + ").");
        }
        if (loan.getStatus() == LoanStatus.CLOSED) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Le prêt est clôturé : la contre-passation d'un paiement soldant n'est pas supportée.");
        }
        AllocationPlan plan = decodeStandardPlan(payment.getAllocation());
        PaymentReversal reversal = reversals.findByPaymentId(paymentId).orElse(null);
        if (reversal != null) {
            if (reversal.getStatus() != PaymentReversal.Status.PENDING) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Ce paiement a déjà été contre-passé.");
            }
            return new Prepared(loan, payment, plan, reversal); // reprise d'une PENDING
        }
        reversal = new PaymentReversal();
        reversal.setPaymentId(paymentId);
        reversal.setReason(reason);
        reversal.setStatus(PaymentReversal.Status.PENDING);
        reversal.setReversedBy(actorId);
        reversals.saveAndFlush(reversal);
        return new Prepared(loan, payment, plan, reversal);
    }

    private CoreBankingGateway.PostingRequest reversalRequest(Loan loan, Payment payment,
                                                              AllocationPlan plan) {
        List<CoreBankingGateway.PostingEntry> entries = new ArrayList<>();
        if (plan.principalTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.debitSystem(
                    "LOAN_PORTFOLIO", plan.principalTotal(), loan.getCurrency()));
        }
        if (plan.interestTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.debitSystem(
                    "LOAN_INTEREST_INCOME", plan.interestTotal(), loan.getCurrency()));
        }
        if (plan.penaltyTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.debitSystem(
                    "LOAN_PENALTY_INCOME", plan.penaltyTotal(), loan.getCurrency()));
        }
        if (plan.insuranceTotal().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.debitSystem(
                    "LOAN_INSURANCE_PAYABLE", plan.insuranceTotal(), loan.getCurrency()));
        }
        entries.add(CoreBankingGateway.PostingEntry.creditAccount(
                loan.getRepaymentAccountId(), payment.getAmount(), loan.getCurrency()));
        return new CoreBankingGateway.PostingRequest("LOAN_REVERSAL",
                loan.getLoanNumber() + ":REV:" + payment.getId(),
                "Contre-passation du paiement " + payment.getId(), entries);
    }

    private ReversalResult finalizeReversal(UUID reversalId,
                                            CoreBankingGateway.PostingResult posting) {
        return tx.execute(status -> {
            PaymentReversal reversal = reversals.findById(reversalId).orElseThrow();
            if (reversal.getStatus() == PaymentReversal.Status.COMPLETED) {
                return result(reversal);
            }
            Payment payment = payments.findById(reversal.getPaymentId()).orElseThrow();
            Loan loan = loans.findByIdForUpdate(payment.getLoanId()).orElseThrow();
            AllocationPlan plan = decodeStandardPlan(payment.getAllocation());
            List<RepaymentInstallment> schedule =
                    installments.findByLoanIdOrderByNumberAsc(loan.getId());
            Map<UUID, RepaymentInstallment> byId = schedule.stream()
                    .collect(Collectors.toMap(RepaymentInstallment::getId, i -> i));
            BigDecimal balance = loan.getOutstandingPrincipal();
            LocalDate today = LocalDate.now(clock);
            for (AllocationPlan.Line line : plan.lines()) {
                RepaymentInstallment inst = byId.get(line.installmentId());
                if (inst == null) {
                    continue;
                }
                BigDecimal principal = line.principal().min(inst.getPrincipalPaid());
                inst.setPrincipalPaid(inst.getPrincipalPaid().subtract(principal));
                inst.setInterestPaid(inst.getInterestPaid()
                        .subtract(line.interest().min(inst.getInterestPaid())));
                inst.setInsurancePaid(inst.getInsurancePaid()
                        .subtract(line.insurance().min(inst.getInsurancePaid())));
                inst.setPenaltyPaid(inst.getPenaltyPaid()
                        .subtract(line.penalty().min(inst.getPenaltyPaid())));
                balance = balance.add(principal);
                if (inst.isFullyPaid()) {
                    inst.setStatus(RepaymentInstallment.Status.PAID);
                } else if (inst.totalRemaining().compareTo(BigDecimal.ZERO) > 0
                        && (inst.getPrincipalPaid().signum() > 0 || inst.getInterestPaid().signum() > 0
                            || inst.getInsurancePaid().signum() > 0 || inst.getPenaltyPaid().signum() > 0)) {
                    inst.setStatus(RepaymentInstallment.Status.PARTIALLY_PAID);
                } else {
                    inst.setStatus(inst.getDueDate().isBefore(today)
                            ? RepaymentInstallment.Status.OVERDUE
                            : RepaymentInstallment.Status.PENDING);
                }
                if (principal.signum() > 0) {
                    reversalEntry(loan, inst, principal, balance, posting);
                }
                if (line.interest().signum() > 0) {
                    reversalEntry(loan, inst, line.interest(), balance, posting);
                }
                if (line.insurance().signum() > 0) {
                    reversalEntry(loan, inst, line.insurance(), balance, posting);
                }
                if (line.penalty().signum() > 0) {
                    reversalEntry(loan, inst, line.penalty(), balance, posting);
                }
            }
            // RG-REP-05 : l'encours est dérivé du sous-grand-livre.
            BigDecimal principalPaid = schedule.stream().map(RepaymentInstallment::getPrincipalPaid)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            loan.setOutstandingPrincipal(loan.getPrincipal().subtract(principalPaid));
            loans.save(loan);

            payment.setStatus(PaymentStatus.REVERSED);
            payments.save(payment);
            reversal.setStatus(PaymentReversal.Status.COMPLETED);
            reversal.setFincorePostingId(posting.postingId());
            reversal.setCompletedAt(clock.instant());
            reversals.save(reversal);
            audit.write("PAYMENT_REVERSED", reversal.getReversedBy(), "CREDIT_MANAGER",
                    "Payment", payment.getId(),
                    "{\"reason\":\"" + reversal.getReason().replace("\"", "'") + "\"}");
            return result(reversal);
        });
    }

    private void reversalEntry(Loan loan, RepaymentInstallment inst, BigDecimal amount,
                               BigDecimal balanceAfter, CoreBankingGateway.PostingResult posting) {
        LoanLedgerEntry entry = new LoanLedgerEntry();
        entry.setLoanId(loan.getId());
        entry.setInstallmentId(inst.getId());
        entry.setEntryType(LoanLedgerEntry.EntryType.REVERSAL);
        entry.setDirection(LoanLedgerEntry.Direction.DEBIT);
        entry.setAmount(amount);
        entry.setBalancePrincipalAfter(balanceAfter.max(BigDecimal.ZERO));
        entry.setFincorePostingId(posting.postingId());
        entry.setExternalReference(posting.externalReference());
        entry.setCreatedAt(clock.instant());
        ledger.save(entry);
    }

    private static ReversalResult result(PaymentReversal reversal) {
        return new ReversalResult(reversal.getId(), reversal.getPaymentId(),
                reversal.getStatus().name(), reversal.getFincorePostingId());
    }

    /** Refuse les plans de remboursement anticipé total (non réversibles). */
    private AllocationPlan decodeStandardPlan(String allocationJson) {
        var node = json.readTree(allocationJson);
        if (node.has("principal") && node.has("indemnity")) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "La contre-passation d'un remboursement anticipé total n'est pas supportée.");
        }
        return json.readValue(allocationJson, AllocationPlan.class);
    }
}
