package com.wince.loancore.simulation.domain;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Demande de simulation de crédit. */
public class SimulationRequest {

    private BigDecimal capital; // P principal
    private BigDecimal tauxAnnuelNominal; // taux nominal annuel
    private int dureeMois; // n en mois
    private String typeAmortissement; // ANNUITY, CONSTANT_PRINCIPAL, BULLET
    private int gracePeriodMonths; // différé grace_period_months
    private BigDecimal fraisDossierPercent; // frais de dossier en %
    private BigDecimal assuranceAnnualPercent; // assurance annuelle en %
    private LocalDate firstDueDate; // date échéance première échéance

    // Getters and setters
    public BigDecimal getCapital() { return capital; }
    public void setCapital(BigDecimal capital) { this.capital = capital; }

    public BigDecimal getTauxAnnuelNominal() { return tauxAnnuelNominal; }
    public void setTauxAnnuelNominal(BigDecimal tauxAnnuelNominal) { this.tauxAnnuelNominal = tauxAnnuelNominal; }

    public int getDureeMois() { return dureeMois; }
    public void setDureeMois(int dureeMois) { this.dureeMois = dureeMois; }

    public String getTypeAmortissement() { return typeAmortissement; }
    public void setTypeAmortissement(String typeAmortissement) { this.typeAmortissement = typeAmortissement; }

    public int getGracePeriodMonths() { return gracePeriodMonths; }
    public void setGracePeriodMonths(int gracePeriodMonths) { this.gracePeriodMonths = gracePeriodMonths; }

    public BigDecimal getFraisDossierPercent() { return fraisDossierPercent; }
    public void setFraisDossierPercent(BigDecimal fraisDossierPercent) { this.fraisDossierPercent = fraisDossierPercent; }

    public BigDecimal getAssuranceAnnualPercent() { return assuranceAnnualPercent; }
    public void setAssuranceAnnualPercent(BigDecimal assuranceAnnualPercent) { this.assuranceAnnualPercent = assuranceAnnualPercent; }

    public LocalDate getFirstDueDate() { return firstDueDate; }
    public void setFirstDueDate(LocalDate firstDueDate) { this.firstDueDate = firstDueDate; }
}