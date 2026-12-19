package com.wince.loancore.disbursement.application;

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
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.product.infrastructure.ProductRepository;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.simulation.domain.SimulationTerms;
import com.wince.loancore.simulation.service.AmortizationCalculator;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Décaissement orchestré (RG-DSB-01..05, protocole RG-INT-04) :
 * <ol>
 *   <li>transaction locale SIGNED → DISBURSING (+ audit) ;</li>
 *   <li><strong>hors transaction</strong>, posting FinCore idempotent
 *       `loan-{id}-disbursement` ;</li>
 *   <li>transaction locale de finalisation : ACTIVE + échéances +
 *       écriture DISBURSEMENT au sous-grand-livre.</li>
 * </ol>
 * Refus métier ⇒ DISBURSEMENT_FAILED ; panne ⇒ DISBURSING récupérable
 * par la reprise planifiée et la relance manuelle (jamais de doublon).
 */
@Service
public class DisbursementService {

    private static final Logger log = LoggerFactory.getLogger(DisbursementService.class);

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final LoanLedgerEntryRepository ledger;
    private final ProductRepository products;
    private final CoreBankingGateway coreBanking;
    private final AuditWriter audit;
    private final Clock clock;
    private final TransactionTemplate tx;

    public DisbursementService(LoanRepository loans,
                               RepaymentInstallmentRepository installments,
                               LoanLedgerEntryRepository ledger,
                               ProductRepository products,
                               CoreBankingGateway coreBanking,
                               AuditWriter audit,
                               Clock clock,
                               PlatformTransactionManager transactionManager) {
        this.loans = loans;
        this.installments = installments;
        this.ledger = ledger;
        this.products = products;
        this.coreBanking = coreBanking;
        this.audit = audit;
        this.clock = clock;
        this.tx = new TransactionTemplate(transactionManager);
    }

    // ── Signature (RG-CTR-02) ──────────────────────────────────────────

    /** Signe le contrat (code de confirmation simulé) puis déclenche le décaissement. */
    public Loan signAndDisburse(UUID customerId, UUID loanId, String confirmationCode, String clientIp) {
        if (confirmationCode == null || !confirmationCode.matches("\\d{6}")) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Code de confirmation invalide : 6 chiffres attendus (simulation).");
        }
        tx.execute(status -> {
            Loan loan = loans.findById(loanId).orElseThrow(() -> LoanService.notFound(loanId));
            if (!loan.getCustomerId().equals(customerId)) {
                throw LoanService.notFound(loanId);
            }
            if (loan.getStatus() == LoanStatus.CONTRACT_ISSUED
                    && loan.getContractValidUntil() != null
                    && LocalDate.now(clock).isAfter(loan.getContractValidUntil())) {
                loan.setStatus(LoanStatus.EXPIRED);
                loans.save(loan);
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Le contrat a expiré (validité 7 jours) : nouveau dossier requis.");
            }
            if (loan.getStatus() != LoanStatus.CONTRACT_ISSUED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Signature impossible depuis le statut " + loan.getStatus() + ".");
            }
            loan.setStatus(LoanStatus.SIGNED);
            loan.setSignedAt(clock.instant());
            loans.save(loan);
            audit.write("LOAN_SIGNED", customerId, "CUSTOMER", "Loan", loanId,
                    "{\"ip\":\"" + clientIp + "\",\"contractSha256\":\"" + loan.getContractSha256() + "\"}");
            return loan;
        });
        return disburse(loanId);
    }

    // ── Décaissement ───────────────────────────────────────────────────

    /** Exécute (ou rejoue) le décaissement d'un prêt SIGNED / DISBURSEMENT_FAILED / DISBURSING. */
    public Loan disburse(UUID loanId) {
        // 1) Intention enregistrée + commit.
        Loan loan = tx.execute(status -> {
            Loan l = loans.findById(loanId).orElseThrow(() -> LoanService.notFound(loanId));
            if (l.getStatus() == LoanStatus.ACTIVE || l.getStatus() == LoanStatus.CLOSED) {
                return l;
            }
            if (l.getStatus() != LoanStatus.SIGNED
                    && l.getStatus() != LoanStatus.DISBURSING
                    && l.getStatus() != LoanStatus.DISBURSEMENT_FAILED) {
                throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                        "Décaissement impossible depuis le statut " + l.getStatus() + ".");
            }
            l.setStatus(LoanStatus.DISBURSING);
            loans.save(l);
            audit.write("LOAN_DISBURSING", null, "SYSTEM", "Loan", loanId,
                    "{\"loanNumber\":\"" + l.getLoanNumber() + "\"}");
            return l;
        });
        if (loan.getStatus() == LoanStatus.ACTIVE || loan.getStatus() == LoanStatus.CLOSED) {
            return loan;
        }

        // 2) Appel FinCore HORS transaction, clé déterministe (RG-DSB-02).
        String externalRef = loan.getLoanNumber() + ":DISB";
        String idempotencyKey = "loan-" + loan.getId() + "-disbursement";
        CoreBankingGateway.PostingResult posting;
        try {
            posting = coreBanking.createPosting(postingRequest(loan, externalRef), idempotencyKey);
        } catch (CoreBankingBusinessException business) {
            // Issue définitive négative : échec franc, aucune échéance (CA-DSB-02).
            tx.execute(status -> {
                Loan l = loans.findById(loanId).orElseThrow();
                l.setStatus(LoanStatus.DISBURSEMENT_FAILED);
                loans.save(l);
                audit.write("LOAN_DISBURSEMENT_FAILED", null, "SYSTEM", "Loan", loanId,
                        "{\"coreCode\":\"" + business.coreCode() + "\",\"httpStatus\":"
                                + business.httpStatus() + "}");
                return l;
            });
            return loans.findById(loanId).orElseThrow();
        }
        // LoanCoreException (panne technique) : on laisse DISBURSING, la reprise
        // relance avec la même clé — jamais de second décaissement (CA-DSB-01).
        return finalizeDisbursement(loanId, posting);
    }

    /** Posting équilibré RG-DSB-01 : débit portefeuille, crédit client (net de frais), crédit frais. */
    private CoreBankingGateway.PostingRequest postingRequest(Loan loan, String externalRef) {
        List<CoreBankingGateway.PostingEntry> entries = new ArrayList<>();
        entries.add(CoreBankingGateway.PostingEntry.debitSystem(
                "LOAN_PORTFOLIO", loan.getPrincipal(), loan.getCurrency()));
        BigDecimal netToClient = loan.getPrincipal().subtract(loan.getFeeAmount());
        entries.add(CoreBankingGateway.PostingEntry.creditAccount(
                loan.getDisbursementAccountId(), netToClient, loan.getCurrency()));
        if (loan.getFeeAmount().signum() > 0) {
            entries.add(CoreBankingGateway.PostingEntry.creditSystem(
                    "LOAN_FEE_INCOME", loan.getFeeAmount(), loan.getCurrency()));
        }
        return new CoreBankingGateway.PostingRequest("LOAN_DISBURSEMENT", externalRef,
                "Décaissement prêt " + loan.getLoanNumber(), entries);
    }

    /** 3) Finalisation locale : ACTIVE + échéances + écriture au sous-grand-livre. */
    public Loan finalizeDisbursement(UUID loanId, CoreBankingGateway.PostingResult posting) {
        return tx.execute(status -> {
            Loan loan = loans.findById(loanId).orElseThrow(() -> LoanService.notFound(loanId));
            if (loan.getStatus() == LoanStatus.ACTIVE) {
                return loan; // déjà finalisé (rejeu concurrent)
            }
            Product product = products.findById(loan.getProductId()).orElseThrow();
            Currency currency = Currency.valueOf(loan.getCurrency());
            LocalDate disbursementDate = LocalDate.now(clock);
            LocalDate firstDue = disbursementDate.plusMonths(1);

            SimulationTerms terms = LoanService.termsFor(product, currency, loan.getPrincipal(),
                    loan.getTermMonths(), firstDue);
            var simulation = AmortizationCalculator.compute(terms);

            loan.setStatus(LoanStatus.ACTIVE);
            loan.setDisbursedAt(clock.instant());
            loan.setFirstDueDate(firstDue);
            loan.setMaturityDate(simulation.maturityDate());
            loan.setOutstandingPrincipal(loan.getPrincipal());
            loans.save(loan);

            for (var sim : simulation.schedule()) {
                RepaymentInstallment inst = new RepaymentInstallment();
                inst.setLoanId(loanId);
                inst.setNumber(sim.number());
                inst.setDueDate(sim.dueDate());
                inst.setPrincipalDue(sim.principalDue());
                inst.setInterestDue(sim.interestDue());
                inst.setInsuranceDue(sim.insuranceDue());
                inst.setFeeDue(sim.feeDue());
                inst.setPenaltyDue(BigDecimal.ZERO.setScale(currency.scale()));
                inst.setPrincipalPaid(BigDecimal.ZERO.setScale(currency.scale()));
                inst.setInterestPaid(BigDecimal.ZERO.setScale(currency.scale()));
                inst.setInsurancePaid(BigDecimal.ZERO.setScale(currency.scale()));
                inst.setPenaltyPaid(BigDecimal.ZERO.setScale(currency.scale()));
                inst.setStatus(RepaymentInstallment.Status.PENDING);
                installments.save(inst);
            }

            LoanLedgerEntry entry = new LoanLedgerEntry();
            entry.setLoanId(loanId);
            entry.setEntryType(LoanLedgerEntry.EntryType.DISBURSEMENT);
            entry.setDirection(LoanLedgerEntry.Direction.DEBIT);
            entry.setAmount(loan.getPrincipal());
            entry.setBalancePrincipalAfter(loan.getPrincipal());
            entry.setFincorePostingId(posting.postingId());
            entry.setExternalReference(posting.externalReference());
            entry.setCreatedAt(clock.instant());
            ledger.save(entry);

            audit.write("LOAN_DISBURSED", null, "SYSTEM", "Loan", loanId,
                    "{\"postingId\":\"" + posting.postingId() + "\",\"amount\":"
                            + loan.getPrincipal().toPlainString() + "}");
            return loan;
        });
    }

    // ── Reprise après panne (RG-INT-05) ────────────────────────────────

    /**
     * Rattrape les prêts bloqués en DISBURSING : si FinCore a le posting,
     * on finalise ; sinon on rejoue le décaissement (même clé).
     */
    public int recoverStuckDisbursements() {
        List<Loan> stuck = loans.findByStatusOrderByCreatedAtAsc(LoanStatus.DISBURSING);
        int recovered = 0;
        for (Loan loan : stuck) {
            try {
                var existing = coreBanking.findPostingByExternalReference(
                        loan.getLoanNumber() + ":DISB");
                if (existing.isPresent()) {
                    finalizeDisbursement(loan.getId(), existing.get());
                } else {
                    disburse(loan.getId());
                }
                recovered++;
            } catch (RuntimeException ex) {
                log.warn("Reprise du prêt {} impossible pour l'instant : {}", loan.getLoanNumber(), ex.getMessage());
            }
        }
        return recovered;
    }

    /**
     * Réconciliation quotidienne (RG-INT-06) : tout écart ⇒ alerte audit,
     * jamais de correction auto. Un posting FinCore peut couvrir plusieurs
     * écritures du sous-grand-livre (un remboursement = capital + intérêts +
     * pénalités + assurance) : on compare donc le <strong>total par référence
     * externe</strong>, pas chaque ligne isolément.
     */
    public int reconcileYesterday() {
        var now = clock.instant();
        var from = now.minus(java.time.Duration.ofDays(1));
        var entriesByReference = ledger.findByCreatedAtBetweenAndFincorePostingIdNotNull(from, now)
                .stream()
                .filter(e -> e.getExternalReference() != null)
                .collect(java.util.stream.Collectors.groupingBy(
                        LoanLedgerEntry::getExternalReference));
        int mismatches = 0;
        for (var group : entriesByReference.entrySet()) {
            String reference = group.getKey();
            var entries = group.getValue();
            java.math.BigDecimal localTotal = entries.stream()
                    .map(LoanLedgerEntry::getAmount)
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
            try {
                var posting = coreBanking.findPostingByExternalReference(reference);
                boolean mismatch = posting.isEmpty()
                        || posting.get().amount().compareTo(localTotal) != 0
                        || entries.stream().anyMatch(e ->
                                !posting.get().postingId().equals(e.getFincorePostingId()));
                if (mismatch) {
                    mismatches++;
                    log.warn("RECON-MISMATCH {} : écritures {} vs FinCore {}",
                            reference, localTotal, posting);
                    tx.execute(status -> {
                        audit.write("RECON_MISMATCH", null, "SYSTEM", "Loan", entries.get(0).getLoanId(),
                                "{\"externalReference\":\"" + reference + "\"}");
                        return null;
                    });
                }
            } catch (RuntimeException ex) {
                log.warn("Réconciliation impossible pour {} : {}", reference, ex.getMessage());
            }
        }
        return mismatches;
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 60_000)
    public void scheduledRecovery() {
        recoverStuckDisbursements();
    }

    @org.springframework.scheduling.annotation.Scheduled(cron = "0 0 2 * * *", zone = "Africa/Porto-Novo")
    public void scheduledReconciliation() {
        reconcileYesterday();
    }

    /** Chemin du PDF de contrat (endpoint de téléchargement). */
    public Path contractPdfPath(Loan loan) {
        return Path.of(loan.getContractPath());
    }
}
