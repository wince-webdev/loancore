package com.wince.loancore.scoring.domain;

import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Définition parsée d'une version de grille (JSONB, RG-SCO-02).
 * Chaque facteur porte soit des bandes numériques (`direction` LE/GE,
 * seuils `min`/`max`, dernière bande à seuil null = le reste), soit des
 * catégories (mapping catégorie → points).
 */
public record ScorecardDefinition(Map<FactorCode, FactorDef> factors) {

    public enum Direction { LE, GE }

    public record Band(BigDecimal threshold, int points, String label) {
    }

    public record FactorDef(Direction direction, int maxPoints,
                            List<Band> bands, Map<String, Integer> categories) {

        /** Première bande qui correspond (l'ordre du JSON fait foi). */
        FactorEvaluation evaluateNumeric(FactorCode code, BigDecimal value, String inputValue) {
            for (Band band : bands) {
                boolean matches = band.threshold() == null
                        || (direction == Direction.LE
                            ? value.compareTo(band.threshold()) <= 0
                            : value.compareTo(band.threshold()) >= 0);
                if (matches) {
                    return new FactorEvaluation(code, inputValue, band.label(),
                            band.points(), maxPoints, false);
                }
            }
            Band last = bands.get(bands.size() - 1);
            return new FactorEvaluation(code, inputValue, last.label(), last.points(), maxPoints, false);
        }

        FactorEvaluation evaluateCategory(FactorCode code, String category, String inputValue) {
            Integer points = categories.get(category);
            if (points == null) {
                points = categories.getOrDefault("OTHER", 0);
            }
            return new FactorEvaluation(code, inputValue, category + " → " + points + " pts",
                    points, maxPoints, false);
        }
    }

    public FactorDef factor(FactorCode code) {
        FactorDef def = factors.get(code);
        if (def == null) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Facteur absent de la définition de grille : " + code);
        }
        return def;
    }

    /** Parse et valide une définition JSON (utilisé au seed comme à l'admin). */
    public static ScorecardDefinition parse(String json, ObjectMapper mapper) {
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (RuntimeException ex) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Définition de grille JSON illisible : " + ex.getMessage());
        }
        JsonNode factorsNode = root.path("factors");
        if (factorsNode.isMissingNode() || !factorsNode.isObject()) {
            throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                    "Définition de grille : objet 'factors' manquant.");
        }
        Map<FactorCode, FactorDef> parsed = new LinkedHashMap<>();
        for (FactorCode code : FactorCode.values()) {
            JsonNode node = factorsNode.path(code.name());
            if (node.isMissingNode()) {
                throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Facteur manquant dans la grille : " + code);
            }
            int maxPoints = node.path("maxPoints").asInt(0);
            List<Band> bands = new ArrayList<>();
            if (node.has("bands")) {
                Direction direction = Direction.valueOf(node.path("direction").asString("LE"));
                for (JsonNode b : node.path("bands")) {
                    BigDecimal threshold = null;
                    if (b.hasNonNull("max")) {
                        threshold = b.path("max").decimalValue();
                    } else if (b.hasNonNull("min")) {
                        threshold = b.path("min").decimalValue();
                    }
                    bands.add(new Band(threshold, b.path("points").asInt(), b.path("label").asString("")));
                }
                parsed.put(code, new FactorDef(direction, maxPoints, List.copyOf(bands), Map.of()));
            } else if (node.has("categories")) {
                Map<String, Integer> categories = new LinkedHashMap<>();
                node.path("categories").properties().forEach(e -> categories.put(e.getKey(), e.getValue().asInt()));
                parsed.put(code, new FactorDef(null, maxPoints, List.of(), Map.copyOf(categories)));
            } else {
                throw new LoanCoreException(ErrorCode.VALIDATION_FAILED,
                        "Facteur " + code + " : ni 'bands' ni 'categories'.");
            }
        }
        return new ScorecardDefinition(Map.copyOf(parsed));
    }
}
