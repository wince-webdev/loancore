# ADR-001 — Architecture en modules métier (package-by-feature)

- **Statut** : accepté
- **Date** : 2026-12-19

## Contexte
LoanCore couvre plusieurs domaines (demande, scoring, prêt, remboursement,
recouvrement, rapports) et doit rester lisible pour un audit et un entretien.

## Décision
Organiser le code **par domaine métier** plutôt que par couche technique :
chaque module a `domain`, `application`, `infrastructure`, `api`. Les
dépendances vont toujours api → application → domain ; l'infrastructure
implémente les ports du domaine.

## Conséquences
- Un chemin de code se lit de bout en bout dans un seul module.
- Les frontières sont visibles (`LoanOriginationPort`, `CoreBankingGateway`).
- Une dépendance entre modules ne passe que par l'application ou un port.
