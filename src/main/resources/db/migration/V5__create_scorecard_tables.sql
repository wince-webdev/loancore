-- =====================================================================
-- V5__create_scorecard_tables.sql
-- Phase L4 — grille de scoring versionnée (RG-SCO-02, annexe B).
-- Une seule version ACTIVE à la fois (garantie par le service :
-- l'activation archive l'ancienne). `definition` est le JSON de la grille :
-- facteurs, direction de comparaison, tranches/seuils et points.
-- =====================================================================

CREATE TABLE scorecard_version (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    version       INT          NOT NULL UNIQUE CHECK (version >= 1),
    status        VARCHAR(10)  NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT','ACTIVE','ARCHIVED')),
    definition    JSONB        NOT NULL,
    created_by    UUID,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    activated_at  TIMESTAMPTZ
);
CREATE INDEX ix_scorecard_version_status ON scorecard_version (status);

-- Grille v1 = annexe B du cahier des charges (1000 points au total).
INSERT INTO scorecard_version (version, status, definition, activated_at) VALUES
(1, 'ACTIVE', '{
  "version": 1,
  "factors": {
    "DTI_AFTER": {"direction": "LE", "maxPoints": 250, "bands": [
      {"max": 0.15, "points": 250, "label": "<= 15 %"},
      {"max": 0.25, "points": 200, "label": "<= 25 %"},
      {"max": 0.33, "points": 130, "label": "<= 33 %"},
      {"max": 0.40, "points": 60,  "label": "<= 40 %"},
      {"max": null, "points": 0,   "label": "> 40 %"}]},
    "AVERAGE_BALANCE_RATIO": {"direction": "GE", "maxPoints": 120, "bands": [
      {"min": 5,   "points": 120, "label": ">= 5x l echeance"},
      {"min": 3,   "points": 90,  "label": ">= 3x"},
      {"min": 1.5, "points": 50,  "label": ">= 1,5x"},
      {"min": 0.5, "points": 20,  "label": ">= 0,5x"},
      {"min": null,"points": 0,   "label": "< 0,5x"}]},
    "INCOME_REGULARITY": {"direction": "LE", "maxPoints": 80, "bands": [
      {"max": 0.15, "points": 80, "label": "<= 15 % d ecart relatif"},
      {"max": 0.30, "points": 50, "label": "<= 30 %"},
      {"max": 0.50, "points": 20, "label": "<= 50 %"},
      {"max": null, "points": 0,  "label": "> 50 %"}]},
    "INSUFFICIENT_FUNDS_REFUSALS": {"direction": "LE", "maxPoints": 50, "bands": [
      {"max": 0,    "points": 50, "label": "0 refus"},
      {"max": 2,    "points": 25, "label": "1 a 2 refus"},
      {"max": null, "points": 0,  "label": ">= 3 refus"}]},
    "INCOME_COHERENCE": {"direction": "GE", "maxPoints": 100, "bands": [
      {"min": 0.9,  "points": 100, "label": "ratio >= 0,9"},
      {"min": 0.7,  "points": 60,  "label": "ratio >= 0,7"},
      {"min": 0.5,  "points": 20,  "label": "ratio >= 0,5"},
      {"min": null, "points": 0,   "label": "ratio < 0,5"}]},
    "EMPLOYMENT_TYPE": {"maxPoints": 80, "categories": {
      "PUBLIC_OR_CDI": 80, "CDD": 50, "INDEPENDANT_FORMEL": 50, "INFORMEL": 25}},
    "SENIORITY": {"direction": "GE", "maxPoints": 70, "bands": [
      {"min": 60,   "points": 70, "label": ">= 60 mois"},
      {"min": 24,   "points": 50, "label": ">= 24 mois"},
      {"min": 12,   "points": 30, "label": ">= 12 mois"},
      {"min": null, "points": 10, "label": "< 12 mois"}]},
    "REPAYMENT_HISTORY": {"maxPoints": 150, "categories": {
      "NONE": 70, "CLEAN": 150, "LATE_LE_30": 90, "LATE_GT_30": 0}},
    "ACCOUNT_AGE": {"direction": "GE", "maxPoints": 40, "bands": [
      {"min": 24,   "points": 40, "label": ">= 24 mois"},
      {"min": 12,   "points": 30, "label": ">= 12 mois"},
      {"min": 6,    "points": 15, "label": ">= 6 mois"},
      {"min": null, "points": 5,  "label": "< 6 mois"}]},
    "AGE": {"maxPoints": 30, "categories": {
      "ADULT_MID": 30, "ADULT_EDGE": 15, "OTHER": 0}},
    "KYC_LEVEL": {"maxPoints": 30, "categories": {
      "LEVEL_3": 30, "LEVEL_2": 20, "OTHER": 0}}
  }
}'::jsonb, now());
