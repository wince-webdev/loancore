# LoanCore — Scoring explicable (phase L4, F-L5)

> Grille **pédagogique** (annexe B du cahier des charges) : elle illustre la
> méthode — facteurs, tranches, points, explicabilité — ce n'est pas un
> modèle de risque validé statistiquement.

## 1. Principe

À la soumission d'une demande (RG-APP-04), le moteur :

1. évalue d'abord les **règles éliminatoires** (knock-outs) ;
2. calcule un **score sur 1000** via 11 facteurs pondérés (grille versionnée) ;
3. en déduit un **grade** (A ≥ 800, B ≥ 650, C ≥ 500, D ≥ 350, E < 350) ;
4. émet une **recommandation** : `AUTO_APPROVE`, `MANUAL_REVIEW`, `AUTO_REJECT` ;
5. **persiste un résultat immuable** (trigger base) avec le détail complet,
   et fait avancer le workflow : APPROVED / AUTO_REJECTED / UNDER_REVIEW.

Le résultat est **déterministe** (CA-SCO-02) : mêmes entrées + même version
de grille = même score. Un `rescore` crée un nouveau résultat sans jamais
écraser l'ancien (RG-SCO-07).

## 2. Knock-outs (KO-*)

Évalués en premier ; un seul suffit à rejeter (`AUTO_REJECT`, RG-SCO-01) :

| Code | Condition |
|---|---|
| `KO-AGE-MIN` | moins de 18 ans |
| `KO-AGE-MAX` | âge à l'échéance > `max_age_at_maturity_years` (65) |
| `KO-KYC` | niveau KYC < niveau minimal du produit |
| `KO-ACTIVE-DEFAULT` | un prêt du **demandeur** est `DEFAULTED` (L6) |
| `KO-DPD` | retard > 30 j sur un prêt du **demandeur** (L6) |
| `KO-DTI` | taux d'endettement après prêt > plafond dur (50 %) |
| `KO-ACCOUNT` | compte de décaissement non `ACTIVE` |
| `KO-DUPLICATE` | autre demande active sur le même produit |

## 3. La grille v1 (annexe B, 1000 points)

| Facteur | Max | Barème (extrait) |
|---|---:|---|
| Taux d'endettement après prêt | 250 | ≤15 %→250 · ≤25 %→200 · ≤33 %→130 · ≤40 %→60 |
| Solde moyen 6 mois / échéance | 120 | ≥5×→120 · ≥3×→90 · ≥1,5×→50 · ≥0,5×→20 |
| Régularité des entrées (écart relatif) | 80 | ≤15 %→80 · ≤30 %→50 · ≤50 %→20 |
| Refus solde insuffisant (6 mois) | 50 | 0→50 · 1–2→25 · ≥3→0 |
| Cohérence revenu déclaré / entrées | 100 | ≥0,9→100 · ≥0,7→60 · ≥0,5→20 |
| Type d'emploi | 80 | CDI/public→80 · CDD→50 · indépendant formel→50 · informel→25 |
| Ancienneté professionnelle | 70 | ≥60 mois→70 · ≥24→50 · ≥12→30 · sinon→10 |
| Historique de remboursement LoanCore | 150 | aucun→70 · soldé propre→150 · retard ≤30 j→90 · >30 j→0 |
| Ancienneté du compte | 40 | ≥24 mois→40 · ≥12→30 · ≥6→15 · sinon→5 |
| Âge | 30 | 25–55 ans→30 · 18–24 ou 56–65→15 |
| Niveau KYC | 30 | LEVEL_3→30 · LEVEL_2→20 |

La définition complète (JSON) est seedée par la migration V5 et pilotable
par `POST /api/v1/admin/scorecards` + `POST /api/v1/admin/scorecards/{id}/activate`
(ADMIN uniquement, RG-SCO-02). Activer une version archive l'ancienne ;
les anciens `scoring_result` restent liés à leur version (CA-SCO-03).

## 4. Recommandation (RG-SCO-05)

- **A/B**, montant ≤ `auto_approval_max_amount` du produit, aucun KO → `AUTO_APPROVE`
- **A/B** au-dessus du plafond d'auto-approbation → revue manuelle
- **C** → `MANUAL_REVIEW` ; **D** → `MANUAL_REVIEW` + motif `SUPERVISOR_REVIEW_REQUIRED`
- **E** ou knock-out → `AUTO_REJECT`
- **Contre-proposition** : si le montant demandé dépasse la capacité
  (plafond DTI produit, 33 % par défaut, au pas de 10 000 XOF), la
  recommandation est forcée en revue manuelle avec le motif
  `COUNTER_PROPOSAL`, et `max_eligible_amount` est stocké (CA-SCO-04).

## 5. Capacité de remboursement (RG-SCO-06)

```
taux d'endettement = (autres charges mensuelles + échéance totale du nouveau prêt)
                     / revenu net mensuel déclaré
```

L'échéance utilisée est celle de la **simulation du produit** (annuité +
assurance), pas une estimation. Le montant maximal éligible est le plus
grand multiple de 10 000 XOF dont le DTI reste ≤ plafond produit.

## 6. Sources des données

| Donnée | Source |
|---|---|
| Revenu, charges, emploi, ancienneté | déclarés par le client (demande) |
| Âge, niveau KYC | instantané figé à la soumission (FinCore) |
| Solde moyen, régularité, refus, ancienneté compte, entrées | `behavior-summary` FinCore (grand livre, L0) |
| Échéance du nouveau prêt | moteur de simulation L2 |
| Historique LoanCore | prêt le plus récent **du client** (L6) : aucun → `NONE`, DPD 0 → `CLEAN`, ≤ 30 → `LATE_LE_30`, > 30 → `LATE_GT_30` |

## 7. Mode dégradé (RG-SCO-08)

Si FinCore est injoignable pour le comportement du compte : les 5 facteurs
comportementaux sont marqués `UNAVAILABLE` (0 point), la recommandation est
forcée à `MANUAL_REVIEW` et le motif `DEGRADED-FINCORE` est ajouté. Le
dossier n'est **jamais** auto-rejeté pour une panne technique.

## 8. Explicabilité (RG-SCO-07)

Chaque résultat stocke, par facteur : valeur d'entrée, tranche retenue,
points/max, et la liste ordonnée des motifs (knock-outs d'abord, puis les
3 facteurs les plus faibles). Lecture : `GET /api/v1/applications/{id}/scoring`.

## 9. Tests

- `ScoringEngineTest` (18) : tableau de profils CA-SCO-01 (chaque KO,
  grades A→E, dégradé, contre-proposition), déterminisme CA-SCO-02.
- `ScoringApiTest` (6) : auto-approbation à la soumission, dégradé,
  KO âge, contre-proposition CA-SCO-04, rescore, activation CA-SCO-03.

## 10. Effets des phases L6-L9 sur le scoring

- Les knock-outs `KO-ACTIVE-DEFAULT` / `KO-DPD` et le facteur d'historique
  lisent les **prêts du demandeur** (jamais ceux des autres clients).
- Un prêt `DEFAULTED`, `WRITTEN_OFF` ou rééchelonné (`restructured`) reste
  visible dans les rapports de risque ; le scoring s'appuie sur son DPD réel.
- Le rééchelonnement ne « blanchit » pas l'historique : le prêt reste marqué
  `restructured` dans `/reports/portfolio`.
- Une contre-passation restaure l'état antérieur du prêt (encours, échéances) ;
  le prochain passage du job de risque recalcule DPD et classe, donc le scoring
  lit toujours un état cohérent.
- Le job de risque quotidien (DPD, classification, courus) est rejouable : le
  scoring ne lit jamais une valeur produite deux fois pour la même journée.
