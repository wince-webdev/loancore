package com.wince.loancore.simulation.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Une ligne du tableau d'amortissement. */
public class Installment {
    private int number; // numéro d'échéance
    private LocalDate dueDate; // date d'échéance
    private BigDecimal capitalRemainingBegin; // capital restant au début
    private BigDecimal interestDue; // intérêt de l'échéance
    private BigDecimal principalDue; // capital de l'échéance
    private BigDecimal insuranceDue; // assurance de l'échéance
    private BigDecimal feeDue; // frais de dossier (répartis ou unique)
    private BigDecimal totalDue; // échéance totale
    private BigDecimal capitalRemainingEnd; // capital restant à la fin
    private String status; // PENDING, PAID, OVERDUE

    // Getters and setters
    public int getNumber() { return number; }
    public void setNumber(int number) { this.number = number; }

    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }

    public BigDecimal getCapitalRemainingBegin() { return capitalRemainingBegin; }
    public void setCapitalRemainingBegin(BigDecimal capitalRemainingBegin) { this.capitalRemainingBegin = capitalRemainingBegin; }

    public BigDecimal getInterestDue() { return interestDue; }
    public void setInterestDue(BigDecimal interestDue) { this.interestDue = interestDue; }

    public BigDecimal getPrincipalDue() { return principalDue; }
    public void setPrincipalDue(BigDecimal principalDue) { this.principalDue = principalDue; }

    public BigDecimal getInsuranceDue() { return insuranceDue; }
    public void setInsuranceDue(BigDecimal insuranceDue) { this.insuranceDue = insuranceDue; }

    public BigDecimal getFeeDue() { return feeDue; }
    public void setFeeDue(BigDecimal feeDue) { this.feeDue = feeDue; }

    public BigDecimal getTotalDue() { return totalDue; }
    public void setTotalDue(BigDecimal totalDue) { this.totalDue = totalDue; }

    public BigDecimal getCapitalRemainingEnd() { return capitalRemainingEnd; }
    public void setCapitalRemainingEnd(BigDecimal capitalRemainingEnd) { this.capitalRemainingEnd = capitalRemainingEnd; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}