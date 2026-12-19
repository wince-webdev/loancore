package com.wince.loancore.compliance.application;

import com.wince.loancore.compliance.domain.AmlAlert;
import com.wince.loancore.compliance.infrastructure.AmlAlertRepository;
import com.wince.loancore.loan.domain.Loan;
import com.wince.loancore.loan.domain.LoanStatus;
import com.wince.loancore.repayment.domain.Payment;
import com.wince.loancore.repayment.domain.PaymentChannel;
import com.wince.loancore.repayment.domain.PaymentStatus;
import com.wince.loancore.repayment.infrastructure.PaymentRepository;
import java.time.Duration;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Règles AML crédit (RG-AML-01), évaluées dans la transaction du paiement :
 * <ul>
 *   <li>{@code LOAN-AML-002} : remboursement total anticipé dans les 30 jours
 *       suivant le décaissement ;</li>
 *   <li>{@code LOAN-AML-003} : au moins 3 remboursements effectués par des
 *       tiers (acteur différent du client) sur le même prêt.</li>
 * </ul>
 * {@code LOAN-AML-001} (retrait externe &gt; 90 % dans l'heure après
 * décaissement) dépend des mouvements FinCore hors LoanCore : documenté comme
 * non calculable localement. Une alerte par règle et par prêt (UNIQUE).
 */
@Service
public class AmlMonitoringService {

    private final AmlAlertRepository alerts;
    private final PaymentRepository payments;

    public AmlMonitoringService(AmlAlertRepository alerts, PaymentRepository payments) {
        this.alerts = alerts;
        this.payments = payments;
    }

    /** À appeler après l'enregistrement d'un paiement alloué. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void afterPayment(Loan loan, Payment payment) {
        long thirdParty = payments.findByLoanIdOrderByCreatedAtAsc(loan.getId()).stream()
                .filter(p -> p.getStatus() == PaymentStatus.COMPLETED)
                .filter(p -> p.getPaidBy() != null
                        && !p.getPaidBy().equals(loan.getCustomerId()))
                .count();
        if (thirdParty >= 3) {
            raise(AmlAlert.THIRD_PARTY_REPAYMENTS, loan, payment.getId(), "MEDIUM",
                    "{\"thirdPartyRepayments\":" + thirdParty + "}");
        }
    }

    /** À appeler après un remboursement anticipé total. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void afterFullEarlyRepayment(Loan loan, Payment payment) {
        if (loan.getStatus() == LoanStatus.CLOSED
                && payment.getChannel() == PaymentChannel.EARLY_REPAYMENT
                && loan.getDisbursedAt() != null
                && payment.getCreatedAt() != null
                && !payment.getCreatedAt().isAfter(
                        loan.getDisbursedAt().plus(Duration.ofDays(30)))) {
            raise(AmlAlert.EARLY_REPAYMENT_WITHIN_30_DAYS, loan, payment.getId(), "HIGH",
                    "{\"disbursedAt\":\"" + loan.getDisbursedAt()
                            + "\",\"repaidAt\":\"" + payment.getCreatedAt() + "\"}");
        }
    }

    private void raise(String ruleCode, Loan loan, java.util.UUID paymentId,
                       String severity, String details) {
        if (alerts.existsByRuleCodeAndLoanId(ruleCode, loan.getId())) {
            return;
        }
        AmlAlert alert = new AmlAlert();
        alert.setRuleCode(ruleCode);
        alert.setCustomerId(loan.getCustomerId());
        alert.setLoanId(loan.getId());
        alert.setPaymentId(paymentId);
        alert.setSeverity(severity);
        alert.setStatus("OPEN");
        alert.setDetails(details);
        alerts.save(alert);
    }
}
