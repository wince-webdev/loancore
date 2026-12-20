# ADR-006 — Sérialisation des remboursements concurrents

- **Statut** : accepté
- **Date** : 2026-12-19

## Contexte
Deux remboursements simultanés sur le même prêt pourraient lire le même état et
sur-allouer une échéance (CA-REP-02).

## Décision
Double garde :
- **verrou pessimiste SQL** `SELECT … FOR UPDATE` sur la ligne `loan` dans les
  transactions de préparation et d'application (RG-REP-07) ;
- **verrou applicatif par prêt** (`LoanLockRegistry`, bandes fixes) autour de
  l'orchestration complète, pour qu'un second paiement ne se planifie pas sur
  un état que le premier n'a pas encore écrit.

## Conséquences
- Résultat identique à une exécution séquentielle ; 20 paiements concurrents
  sont testés.
- Le verrou applicatif est par instance : en multi-nœuds, le verrou SQL reste
  la garantie d'intégrité et le plan est revalidé avant application.
