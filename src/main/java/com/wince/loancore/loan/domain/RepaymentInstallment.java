package com.wince.loancore.loan.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Échéance persistante du prêt (§7.3) — générée au décaissement. */
@Entity
@Table(name = "repayment_installment")
public class RepaymentInstallment {

    public enum Status { PENDING, PARTIALLY_PAID, PAID, OVERDUE }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "loan_id", nullable = false)
    private UUID loanId;

    @Column(name = "number", nullable = false)
    private int number;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "principal_due", precision = 19, scale = 4, nullable = false)
    private BigDecimal principalDue;

    @Column(name = "interest_due", precision = 19, scale = 4, nullable = false)
    private BigDecimal interestDue;

    @Column(name = "insurance_due", precision = 19, scale = 4, nullable = false)
    private BigDecimal insuranceDue;

    @Column(name = "fee_due", precision = 19, scale = 4, nullable = false)
    private BigDecimal feeDue;

    @Column(name = "penalty_due", precision = 19, scale = 4, nullable = false)
    private BigDecimal penaltyDue;

    @Column(name = "principal_paid", precision = 19, scale = 4, nullable = false)
    private BigDecimal principalPaid;

    @Column(name = "interest_paid", precision = 19, scale = 4, nullable = false)
    private BigDecimal interestPaid;

    @Column(name = "insurance_paid", precision = 19, scale = 4, nullable = false)
    private BigDecimal insurancePaid;

    @Column(name = "penalty_paid", precision = 19, scale = 4, nullable = false)
    private BigDecimal penaltyPaid;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** Reste dû d'un composant (jamais négatif). */
    public static BigDecimal remaining(BigDecimal due, BigDecimal paid) {
        BigDecimal left = due.subtract(paid);
        return left.signum() > 0 ? left : BigDecimal.ZERO;
    }

    public BigDecimal remainingPrincipal() { return remaining(principalDue, principalPaid); }
    public BigDecimal remainingInterest() { return remaining(interestDue, interestPaid); }
    public BigDecimal remainingInsurance() { return remaining(insuranceDue, insurancePaid); }
    public BigDecimal remainingPenalty() { return remaining(penaltyDue, penaltyPaid); }

    /** Reste dû hors pénalités (base du DPD et du calcul de pénalité, RG-COL-01/02). */
    public BigDecimal scheduledRemaining() {
        return remainingPrincipal().add(remainingInterest())
                .add(remainingInsurance()).add(remaining(feeDue, BigDecimal.ZERO));
    }

    /** Reste dû total, pénalités incluses (montant d'un paiement soldant). */
    public BigDecimal totalRemaining() {
        return scheduledRemaining().add(remainingPenalty());
    }

    /** Soldée : chaque composant est payé au moins à hauteur du dû. */
    public boolean isFullyPaid() {
        return totalRemaining().signum() == 0;
    }

    /**
     * Jours de retard (RG-COL-01) : jours depuis la plus ancienne échéance
     * non soldée, hors pénalités. 0 si tout est à jour.
     */
    public static int daysPastDue(java.util.List<RepaymentInstallment> schedule, LocalDate date) {
        return schedule.stream()
                .filter(i -> i.scheduledRemaining().signum() > 0)
                .map(RepaymentInstallment::getDueDate)
                .filter(d -> d.isBefore(date))
                .mapToInt(d -> (int) java.time.temporal.ChronoUnit.DAYS.between(d, date))
                .max()
                .orElse(0);
    }

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public UUID getLoanId() { return loanId; }
    public void setLoanId(UUID loanId) { this.loanId = loanId; }
    public int getNumber() { return number; }
    public void setNumber(int number) { this.number = number; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public BigDecimal getPrincipalDue() { return principalDue; }
    public void setPrincipalDue(BigDecimal principalDue) { this.principalDue = principalDue; }
    public BigDecimal getInterestDue() { return interestDue; }
    public void setInterestDue(BigDecimal interestDue) { this.interestDue = interestDue; }
    public BigDecimal getInsuranceDue() { return insuranceDue; }
    public void setInsuranceDue(BigDecimal insuranceDue) { this.insuranceDue = insuranceDue; }
    public BigDecimal getFeeDue() { return feeDue; }
    public void setFeeDue(BigDecimal feeDue) { this.feeDue = feeDue; }
    public BigDecimal getPenaltyDue() { return penaltyDue; }
    public void setPenaltyDue(BigDecimal penaltyDue) { this.penaltyDue = penaltyDue; }
    public BigDecimal getPrincipalPaid() { return principalPaid; }
    public void setPrincipalPaid(BigDecimal principalPaid) { this.principalPaid = principalPaid; }
    public BigDecimal getInterestPaid() { return interestPaid; }
    public void setInterestPaid(BigDecimal interestPaid) { this.interestPaid = interestPaid; }
    public BigDecimal getInsurancePaid() { return insurancePaid; }
    public void setInsurancePaid(BigDecimal insurancePaid) { this.insurancePaid = insurancePaid; }
    public BigDecimal getPenaltyPaid() { return penaltyPaid; }
    public void setPenaltyPaid(BigDecimal penaltyPaid) { this.penaltyPaid = penaltyPaid; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
}
