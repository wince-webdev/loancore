package com.wince.loancore.scoring.service;

import com.wince.loancore.scoring.domain.DTIFactor;
import com.wince.loancore.scoring.domain.SoldeMoyenFactor;
import com.wince.loancore.scoring.domain.RegulariteEntreesFactor;
import com.wince.loancore.scoring.domain.RefusSoldeInsuffisantFactor;
import com.wince.loancore.scoring.domain.CohérenceRevenuFactor;
import com.wince.loancore.scoring.domain.TypeEmploymentFactor;
import com.wince.loancore.scoring.domain.AnciennetéProfessionnelleFactor;
import com.wince.loancore.scoring.domain.ÂgeFactor;
import com.wince.loancore.scoring.domain.NiveauKYCFactor;
import com.wince.loancore.scoring.domain.ScoringFactor;
import com.wince.loancore.scoring.domain.ScoreResult;
import java.math.BigDecimal;
import java.util.*;

public class ScoringConfiguration {

    /** Facteurs de scoring par défaut (version 1). */
    public static List<ScoringFactor> getFacteursVersionActuelle() {
        List<ScoringFactor> facteurs = new ArrayList<>();

        // Facteurs non knock-out d'abord
        facteurs.add(new DTIFactor()); // RG-SCO-03 facteur 1
        facteurs.add(new SoldeMoyenFactor()); // RG-SCO-03 facteur 2
        facteurs.add(new RegulariteEntreesFactor()); // RG-SCO-03 facteur 3
        facteurs.add(new RefusSoldeInsuffisantFactor()); // RG-SCO-03 facteur 4
        facteurs.add(new CohérenceRevenuFactor()); // RG-SCO-03 facteur 5
        facteurs.add(new TypeEmploymentFactor()); // RG-SCO-03 facteur 6
        facteurs.add(new AnciennetéProfessionnelleFactor()); // RG-SCO-03 facteur 7
        facteurs.add(new ÂgeFactor()); // RG-SCO-03 facteur 8
        facteurs.add(new NiveauKYCFactor()); // RG-SCO-03 facteur 9

        // Facteurs knock-out (évalués en priorité - RG-SCO-01)
        // On peut les marquer en les ajoutant après ou en les traitant séparément
        // Pour l'instant, on les ajoute tous et le moteur gère l'ordre

        return facteurs;
    }

    /** Map des codes knock-out (RG-SCO-01). */
    public static Map<String, Integer> getCodesKnockOut() {
        Map<String, Integer> codes = new HashMap<>();
        codes.put("KO-AGE-MIN", 0); // < 18 ans
        codes.put("KO-AGE-MAX", 0); // âge à l'échéance > âge maximal
        codes.put("KO-KYC", 0); // niveau KYC insuffisant
        codes.put("KO-ACTIVE-DEFAULT", 0); // prêt en défaut
        codes.put("KO-DPD", 0); // retard > 30 j sur un prêt actif
        codes.put("KO-DTI", 0); // DTI > plafond dur (50% par défaut)
        codes.put("KO-ACCOUNT", 0); // compte gelé/clôturé
        codes.put("KO-DUPLICATE", 0); // demande active existante
        return codes;
    }

    /** Libellés des facteurs pour l'explicabilité (RG-SCO-07). */
    public static Map<String, String> getLibellésFacteurs() {
        Map<String, String> libellés = new LinkedHashMap<>();
        libellés.put("Taux d'endettement après prêt", "DTI after loan");
        libellés.put("Solde moyen 6 mois / échéance totale", "Avg balance 6mo / installment");
        libellés.put("Régularité des entrées", "Entry regularity 6mo");
        libellés.put("Refus pour solde insuffisant", "Insuf. funds refusals 6mo");
        libellés.put("Cohérence revenu déclaré", "Income consistency");
        libellés.put("Type d'emploi", "Employment type");
        libellés.put("Ancienneté professionnelle", "Professional seniority");
        libellés.put("Âge", "Age");
        libellés.put("Niveau KYC", "KYC level");
        return libellés;
    }

    /** grille de score version 1 (RG-SCO-02) - points sur 1000 */
    public static int[] getBarèmeVersion1() {
        // Retourne les seuils de grade
        return new int[]{800, 650, 500, 350, 0}; // A, B, C, D, E
    }
}