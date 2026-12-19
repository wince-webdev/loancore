package com.wince.loancore.loan.application;

import com.wince.loancore.application.application.LoanOriginationPort;
import com.wince.loancore.application.domain.LoanApplication;
import com.wince.loancore.compliance.application.AuditWriter;
import com.wince.loancore.contract.application.ContractPdfService;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.loan.domain.RepaymentInstallment;
import com.wince.loancore.loan.infrastructure.LoanRepository;
import com.wince.loancore.loan.infrastructure.RepaymentInstallmentRepository;
import com.wince.loancore.product.domain.Product;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.domain.SimulationTerms;
import com.wince.loancore.simulation.service.AmortizationCalculator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Origination du prêt (RG-CTR-01) : à l'approbation, crée le prêt
 * CONTRACT_ISSUED avec des conditions figées (copiées du produit et de
 * la décision), génère le contrat PDF (SHA-256) valable 7 jours.
 * L'échéancier persistant est généré au décaissement (RG-DSB-03).
 */
@Service
@Transactional
public class LoanService implements LoanOriginationPort {

    /** Rôles du personnel pouvant voir tous les prêts (§6). */
    static final Set<String> STAFF_ROLES =
            Set.of("LOAN_OFFICER", "CREDIT_MANAGER", "COLLECTOR", "ADMIN", "AUDITOR");

    private final LoanRepository loans;
    private final RepaymentInstallmentRepository installments;
    private final ContractPdfService contractPdf;
    private final AuditWriter audit;
    private final Clock clock;
    private final Path contractsPath;

    public LoanService(LoanRepository loans, RepaymentInstallmentRepository installments,
                       ContractPdfService contractPdf, AuditWriter audit, Clock clock,
                       @Value("${loancore.storage.contracts-path:./storage/contracts}") String contractsPath) {
        this.loans = loans;
        this.installments = installments;
        this.contractPdf = contractPdf;
        this.audit = audit;
        this.clock = clock;
        this.contractsPath = Path.of(contractsPath);
    }

    @Override
    public UUID createFromApproval(LoanApplication application, Product product) {
        if (loans.findByApplicationId(application.getId()).isPresent()) {
            return loans.findByApplicationId(application.getId()).orElseThrow().getId();
        }
        LocalDate today = LocalDate.now(clock);
        Currency currency = Currency.valueOf(product.getCurrency());
        SimulationTerms terms = termsFor(product, currency, application.getApprovedAmount(),
                application.getApprovedTermMonths(), today.plusMonths(1));
        SimulationResponse preview = AmortizationCalculator.compute(terms);

        Loan loan = new Loan();
        loan.setLoanNumber(nextLoanNumber(today.getYear()));
        loan.setApplicationId(application.getId());
        loan.setCustomerId(application.getCustomerId());
        loan.setProductId(product.getId());
        loan.setPrincipal(application.getApprovedAmount());
        loan.setCurrency(product.getCurrency());
        loan.setAnnualNominalRate(product.getAnnualNominalRate());
        loan.setTermMonths(application.getApprovedTermMonths());
        loan.setGracePeriodMonths(product.getGracePeriodMonths());
        loan.setFirstDueDate(today.plusMonths(1));
        loan.setMaturityDate(today.plusMonths(1L + product.getGracePeriodMonths()
                + application.getApprovedTermMonths() - 1));
        loan.setFeeAmount(preview.originationFee());
        loan.setInsuranceMonthly(preview.schedule().get(0).insuranceDue());
        loan.setTeg(preview.teg());
        loan.setStatus(LoanStatus.CONTRACT_ISSUED);
        loan.setDisbursementAccountId(application.getDisbursementAccountId());
        loan.setRepaymentAccountId(application.getRepaymentAccountId());
        loan.setOutstandingPrincipal(preview.principal());
        loan.setContractValidUntil(today.plusDays(7));
        loan.setCreatedAt(clock.instant());
        Loan saved = loans.saveAndFlush(loan);

        byte[] pdf = contractPdf.generate(saved, product, preview);
        String sha256 = ContractPdfService.sha256Hex(pdf);
        Path target = contractsPath.resolve(saved.getId() + ".pdf");
        try {
            Files.createDirectories(contractsPath);
            Files.write(target, pdf);
        } catch (IOException ex) {
            throw new LoanCoreException(ErrorCode.INTERNAL_ERROR, "Stockage du contrat impossible.");
        }
        saved.setContractSha256(sha256);
        saved.setContractPath(target.toString());
        saved = loans.save(saved);

        audit.write("LOAN_CONTRACT_ISSUED", null, "SYSTEM", "Loan", saved.getId(),
                "{\"loanNumber\":\"" + saved.getLoanNumber() + "\",\"sha256\":\"" + sha256 + "\"}");
        return saved.getId();
    }

    /** Conditions de simulation d'un prêt (utilisées contrat + décaissement). */
    public static SimulationTerms termsFor(Product product, Currency currency, java.math.BigDecimal amount,
                                           int termMonths, LocalDate firstDue) {
        java.math.BigDecimal fee = AmortizationCalculator.originationFee(amount,
                product.getOriginationFeePercent(), product.getOriginationFeeMin(),
                product.getOriginationFeeMax(), currency.scale());
        return new SimulationTerms(amount, product.getAnnualNominalRate(), termMonths,
                product.getAmortizationType(), product.getGracePeriodMonths(), fee,
                product.getInsuranceAnnualPercent() != null ? product.getInsuranceAnnualPercent()
                        : java.math.BigDecimal.ZERO,
                currency, firstDue);
    }

    // ── Lectures (appartenance §6) ─────────────────────────────────────

    @Transactional(readOnly = true)
    public Loan visibleTo(UUID actorId, String actorRole, UUID loanId) {
        Loan loan = loans.findById(loanId)
                .orElseThrow(() -> notFound(loanId));
        if (!STAFF_ROLES.contains(actorRole) && !loan.getCustomerId().equals(actorId)) {
            throw notFound(loanId); // 404, jamais 403 (§6)
        }
        return loan;
    }

    @Transactional(readOnly = true)
    public List<Loan> listFor(UUID actorId, String actorRole) {
        return STAFF_ROLES.contains(actorRole)
                ? loans.findAll().stream()
                        .sorted((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt())).toList()
                : loans.findByCustomerIdOrderByCreatedAtDesc(actorId);
    }

    /** Échéancier persisté, ou prévisionnel tant que le décaissement n'a pas eu lieu. */
    @Transactional(readOnly = true)
    public List<com.wince.loancore.simulation.domain.Installment> scheduleFor(Loan loan, Product product) {
        List<RepaymentInstallment> stored = installments.findByLoanIdOrderByNumberAsc(loan.getId());
        if (!stored.isEmpty()) {
            return stored.stream().map(i -> new com.wince.loancore.simulation.domain.Installment(
                    i.getNumber(), i.getDueDate(), null, i.getInterestDue(), i.getPrincipalDue(),
                    i.getInsuranceDue(), i.getFeeDue(), totalOf(i), null)).toList();
        }
        Currency currency = Currency.valueOf(loan.getCurrency());
        return AmortizationCalculator.compute(termsFor(product, currency, loan.getPrincipal(),
                loan.getTermMonths(), loan.getFirstDueDate())).schedule();
    }

    public static java.math.BigDecimal totalOf(RepaymentInstallment i) {
        return i.getPrincipalDue().add(i.getInterestDue()).add(i.getInsuranceDue())
                .add(i.getFeeDue()).add(i.getPenaltyDue());
    }

    public static LoanCoreException notFound(UUID id) {
        return new LoanCoreException(ErrorCode.RESOURCE_NOT_FOUND, "Prêt introuvable : " + id);
    }

    private String nextLoanNumber(int year) {
        String prefix = "LN-" + year + "-";
        long count = loans.countByLoanNumberPrefix(prefix + "%");
        return prefix + String.format("%06d", count + 1);
    }
}
