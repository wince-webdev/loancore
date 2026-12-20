# ADR-004 — Sous-grand-livre immuable et encours dérivé

- **Statut** : accepté
- **Date** : 2026-12-19

## Contexte
Un compteur `outstanding_principal` mis à jour « à la main » peut dériver
silencieusement (bug, rejeu, concurrence) et masquer une incohérence comptable.

## Décision
`loan_ledger_entry` est **append-only** (trigger anti-`UPDATE`/`DELETE`).
Après chaque allocation, l'encours est **recalculé** :
`outstanding = principal − Σ principal_paid` (RG-REP-05). Une contre-passation
ajoute des écritures inverses au lieu d'effacer l'historique.

## Conséquences
- Toute incohérence est détectable au lieu d'être propagée.
- Les corrections sont des écritures, jamais des suppressions (audit).
- Les tests peuvent vérifier l'invariant après chaque opération.
