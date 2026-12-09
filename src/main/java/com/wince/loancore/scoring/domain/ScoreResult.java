package com.wince.loancore.scoring.domain;

/** Résultat d'évaluation d'un facteur de scoring. */
public class ScoreResult {

    private String tranche; // ex: "≤ 15 %", "250-33 %", etc.
    private int points; // points attribués (0-250 par exemple)
    private String motif; // motif descriptif

    public String getTranche() { return tranche; }
    public ScoreResult setTranche(String tranche) { this.tranche = tranche; return this; }

    public int getPoints() { return points; }
    public ScoreResult setPoints(int points) { this.points = points; return this; }

    public String getMotif() { return motif; }
    public ScoreResult setMotif(String motif) { this.motif = motif; return this; }
}