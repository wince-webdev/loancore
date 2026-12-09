package com.wince.loancore.simulation.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Réponse de simulation contenant le tableau d'amortissement. */
public class SimulationResponse {

    private BigDecimal capital; // principal
    private BigDecimal tauxAnnuelNominal; // taux nominal annuel
    private int dureeMois; // nombre d'échéances
    private String typeAmortissement;
    private BigDecimal mensualite; // échéance constante (pour ANNUITY)
    private BigDecimal montantTotalCredit; // capital + intérêts + assurance + frais
    private BigDecimal totalInterets; // Σ intérêts
    private BigDecimal totalFrais; // frais de dossier
    private BigDecimal totalAssurance; // Σ assurance
    private BigDecimal teg; // TEG annuel
    private LocalDate dateFin; // date fin du prêt
    private List<Installment> tableauAmortissement; // échéancier détaillé

    // Getters and setters
    public BigDecimal getCapital() { return capital; }
    public void setCapital(BigDecimal capital) { this.capital = capital; }

    public BigDecimal getTauxAnnuelNominal() { return tauxAnnuelNominal; }
    public void setTauxAnnuelNominal(BigDecimal tauxAnnuelNominal) { this.tauxAnnuelNominal = tauxAnnuelNominal; }

    public int getDureeMois() { return dureeMois; }
    public void setDureeMois(int dureeMois) { this.dureeMois = dureeMois; }

    public String getTypeAmortissement() { return typeAmortissement; }
    public void setTypeAmortissement(String typeAmortissement) { this.typeAmortissement = typeAmortissement; }

    public BigDecimal getMensualite() { return mensualite; }
    public void setMensualite(BigDecimal mensualite) { this.mensualite = mensualite; }

    public BigDecimal getMontantTotalCredit() { return montantTotalCredit; }
    public void setMontantTotalCredit(BigDecimal montantTotalCredit) { this.montantTotalCredit = montantTotalCredit; }

    public BigDecimal getTotalInterets() { return totalInterets; }
    public void setTotalInterets(BigDecimal totalInterets) { this.totalInterets = totalInterets; }

    public BigDecimal getTotalFrais() { return totalFrais; }
    public void setTotalFrais(BigDecimal totalFrais) { this.totalFrais = totalFrais; }

    public BigDecimal getTotalAssurance() { return totalAssurance; }
    public void setTotalAssurance(BigDecimal totalAssurance) { this.totalAssurance = totalAssurance; }

    public BigDecimal getTeg() { return teg; }
    public void setTeg(BigDecimal teg) { this.teg = teg; }

    public LocalDate getDateFin() { return dateFin; }
    public void setDateFin(LocalDate dateFin) { this.dateFin = dateFin; }

    public List<Installment> getTableauAmortissement() { return tableauAmortissement; }
    public void setTableauAmortissement(List<Installment> tableauAmortissement) { this.tableauAmortissement = tableauAmortissement; }
}

