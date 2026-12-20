# Glossaire LoanCore

## Métier crédit

| Terme | Définition |
|---|---|
| **Échéance / échéancier** | Tableau des dates et montants dus (capital, intérêts, assurance, frais). L'échéancier du prêt est persisté au décaissement. |
| **Allocation** | Répartition d'un paiement sur les échéances : pénalités → assurance → intérêts → capital, échéance la plus ancienne d'abord. |
| **Principal / capital** | Montant prêté, hors intérêts. |
| **TEG** | Taux effectif global : coût réel du crédit (intérêts, frais, assurance), calculé par équation de flux. |
| **DPD** | *Days Past Due* : jours de retard depuis la plus ancienne échéance impayée. |
| **PAR30 / PAR90** | *Portfolio at Risk* : encours des prêts en retard de plus de 30 (resp. 90) jours / encours total. |
| **Balance âgée** | Encours réparti par tranche de retard (0, 1-30, 31-60, 61-90, > 90). |
| **Provision** | Réserve comptable = encours × taux de provision de la classe de risque. |
| **Classe de risque** | PERFORMING, WATCH, SUBSTANDARD, DOUBTFUL, LOSS (selon DPD). |
| **Défaut (`DEFAULTED`)** | Prêt à plus de 90 jours de retard. |
| **Passage en perte (`WRITTEN_OFF`)** | Radiation d'un prêt irrécouvrable, décidée par un CREDIT_MANAGER avec motif. |
| **Recouvrement** | Actions pour obtenir le paiement : relances, tâches assignées, promesses de paiement. |
| **Remboursement anticipé** | Solde avant terme (total) ou remboursement partiel avec réduction de durée ou d'échéance. |
| **Rééchelonnement** | Modification d'un prêt en retard (durée allongée, taux éventuellement changé) avec motif. |
| **Contre-passation** | Annulation d'un paiement par des écritures inverses (jamais par suppression). |
| **Certificat de solde** | Attestation PDF émise quand le prêt est intégralement remboursé. |

## Technique

| Terme | Définition |
|---|---|
| **ACID** | Atomicité, cohérence, isolation, durabilité d'une transaction. |
| **Idempotence** | Rejouer la même opération donne le même résultat sans effet supplémentaire. |
| **Clé d'idempotence** | Identifiant unique d'une requête (client) ou d'un appel FinCore (déterministe). |
| **Posting** | Écriture comptable équilibrée envoyée à FinCore (débit = crédit). |
| **Sous-grand-livre** | Journal append-only des mouvements d'un prêt, source de vérité de l'encours. |
| **Outbox transactionnelle** | Table d'événements écrite dans la transaction métier, relayée ensuite. |
| **`job_run`** | Trace d'un traitement planifié, unique par (nom, jour métier) : garde d'idempotence. |
| **Verrou pessimiste** | `SELECT … FOR UPDATE` : la ligne est verrouillée jusqu'au commit. |
| **Circuit breaker** | Coupe-circuit : après N échecs, échec rapide pendant un délai avant une tentative pilote. |
| **Backoff exponentiel** | Délai doublé entre chaque tentative de retry. |
| **Cohérence éventuelle** | Un état intermédiaire est rattrapé par un processus de reprise. |
| **CorrelationId** | Identifiant de requête propagé dans les logs des deux services. |
| **RFC 9457** | Format standard d'erreur `application/problem+json` (type/title/status/detail). |
| **Flyway** | Outil de migration de schéma versionnée (V1, V2… jamais modifiées une fois appliquées). |
| **Testcontainers** | Démarre un vrai PostgreSQL dans Docker pour les tests d'intégration. |
| **Séparation des tâches** | La personne qui prépare une décision ne peut pas la valider (quatre yeux). |
| **ADMIN / SEUIL SUPERVISEUR** | Au-delà d'un montant (`supervisor_threshold_amount`), un CREDIT_MANAGER doit décider. |
| **30/360** | Convention de calcul d'intérêts : chaque mois = 30 jours. |
