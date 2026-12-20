# ADR-005 — Traitements quotidiens idempotents par `(job, jour métier)`

- **Statut** : accepté
- **Date** : 2026-12-19

## Contexte
Les batchs (retards, pénalités, prélèvements, recouvrement, instantané) peuvent
être relancés après un échec, un redémarrage ou une manipulation d'exploitation.
Rejouer la journée ne doit jamais créer de doublon financier.

## Décision
- `job_run (job_name, business_date)` est réservé par
  `INSERT … ON CONFLICT DO NOTHING` ; une journée `SUCCESS` n'est pas rejouée,
  une `FAILED` peut l'être.
- Chaque effet porte en plus une garde unitaire : référence de pénalité
  `PEN-{échéance}-{date}`, créneau de tentative `(échéance, date)`, clé
  idempotente de paiement, index unique partiel pour l'outbox et les tâches.

## Conséquences
- Une double exécution concurrente est inoffensive.
- Le rattrapage est automatique : la pénalité est recalculée en cible, pas en
  incrément journalier.
- Le jour métier est un paramètre explicite : les tests simulent 100 jours sans
  dépendre de l'horloge murale.
