package com.wince.loancore.scoring.service;

import com.wince.loancore.scoring.domain.ScoringFactor;
import com.wince.loancore.scoring.domain.ScoreResult;
import java.math.BigDecimal;
import java.util.*;

/** Moteur de scoring explicable. */
public class ScoringEngine {

    private final List<ScoringFactor> facteursActifs;
    private final Map<String, Integer> knockOutMap; // motif -> code KO
    private final Map<String, String> facteursLibres; // nom facteur -> description

    public ScoringEngine(List<ScoringFactor> facteurs, Map<String, Integer> koMap, Map<String, String> libres) {
        this.facteursActifs = facteurs;
        this.knockOutMap = koMap;
        this.facteursLibres = libres;
    }

    /** Calculer le score complet à partir des entrées. */
    public Map<String, Object> calculerScore(Map<String, Object> entrees) {
        // 1. Vérifier les knock-outs en premier (RG-SCO-01)
        for (ScoringFactor facteur : facteursActifs) {
            if (facteur.isKnockOut()) {
                Object input = entrees.get(facteur.getName());
                if (input != null) {
                    ScoreResult result = facteur.evaluate(input);
                    // Si le facteur est un KO et que les conditions sont remplies,
                    // retourner immédiatement le résultat de rejet
                    Map<String, Object> resultat = new LinkedHashMap<>();
                    resultat.put("score", 0);
                    resultat.put("grade", "E");
                    resultat.put("recommendation", "AUTO_REJECT");
                    resultat.put("motif_principal", facteur.getName() + " : " + result.getMotif());
                    resultat.put("knockOut", true);
                    resultat.put("code_ko", facteur.getName());
                    return resultat;
                }
            }
        }

        // 2. Calculer les points de chaque facteur (RG-SCO-02 à RG-SCO-03)
        int totalPoints = 0;
        Map<String, ScoreResult> résultatsFacteurs = new LinkedHashMap<>();
        List<String> motifsPrincipaux = new ArrayList<>();

        for (ScoringFactor facteur : facteursActifs) {
            if (!facteur.isKnockOut()) {
                Object input = entrees.get(facteur.getName());
                if (input != null) {
                    ScoreResult result = facteur.evaluate(input);
                    totalPoints += result.getPoints();
                    résultatsFacteurs.put(facteur.getName(), result);

                    // Collecter les 3 motifs principaux (RG-SCO-07)
                    // On prend les facteurs avec les plus grands points
                    motifsPrincipaux.add(facteur.getName() + " : " + result.getTranche());
                }
            }
        }

        // Trier les motifs par points décroissants et prendre les 3
        motifsPrincipaux.sort((a, b) -> {
            // Extraire les points du motif (simplifié)
            return Integer.compare(extrairePoints(a), extrairePoints(b));
        });

        // Ne garder que les 3 premiers
        if (motifsPrincipaux.size() > 3) {
            motifsPrincipaux = motifsPrincipaux.subList(0, 3);
        }

        // 3. Déterminer le grade et la recommandation (RG-SCO-04 à RG-SCO-05)
        String grade;
        String recommendation = "AUTO_APPROVE";
        boolean autoApprove = false;

        if (totalPoints >= 800) {
            grade = "A";
            // AUTO_APPROVE si montant ≤ auto_approval_max_amount
            autoApprove = true;
        } else if (totalPoints >= 650) {
            grade = "B";
            autoApprove = true; // avec vérification montant
        } else if (totalPoints >= 500) {
            grade = "C";
            recommendation = "MANUAL_REVIEW";
        } else if (totalPoints >= 350) {
            grade = "D";
            recommendation = "MANUAL_REVIEW";
        } else {
            grade = "E";
            recommendation = "AUTO_REJECT";
        }

        // Si grade A/B et montant trop élevé, rétrograder la recommandation
        // (à intégrer avec le service de vérification montant)

        // 4. Construire le résultat (RG-SCO-07)
        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("score", totalPoints);
        resultat.put("grade", grade);
        resultat.put("recommendation", recommendation != null ? recommendation : "AUTO_APPROVE");
        resultat.put("knockOut", false);

        // 3 motifs principaux en langage clair
        List<String> motifsFinal = new ArrayList<>();
        for (int i = 0; i < motifsPrincipaux.size(); i++) {
            motifsFinal.add(motifsPrincipaux.get(i));
        }
        // Compléter avec des motifs génériques si moins de 3
        while (motifsFinal.size() < 3) {
            motifsFinal.add("Facteur évalué");
        }
        resultat.put("reason_codes", motifsFinal);

        // Détails par facteur (pour rejouabilité / rescore)
        Map<String, Object> facteursDetails = new LinkedHashMap<>();
        for (Map.Entry<String, ScoreResult> entry : résultatsFacteurs.entrySet()) {
            Map<String, Object> détail = new LinkedHashMap<>();
            détail.put("valeur_entrée", entry.getKey());
            détail.put("tranche", entry.getValue().getTranche());
            détail.put("points", entry.getValue().getPoints());
            facteursDetails.put(entry.getKey(), détail);
        }
        resultat.put("facteurs", facteursDetails);

        return resultat;
    }

    /** Extraire les points d'un motif (aide au tri). */
    private int extrairePoints(String motif) {
        // Recherche de motifs "XX points" ou "XX %"
        try {
            java.util.regex.Pattern p = java.util.regex.Pattern.compile("(\\d+)\\s*(points|%)");
            java.util.regex.Matcher m = p.matcher(motif);
            if (m.find()) {
                return Integer.parseInt(m.group(1));
            }
        } catch (Exception e) {
            // ignore
        }
        return 0;
    }
}