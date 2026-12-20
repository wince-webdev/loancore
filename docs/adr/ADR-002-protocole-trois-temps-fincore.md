# ADR-002 — Protocole en 3 temps pour tout appel FinCore

- **Statut** : accepté
- **Date** : 2026-12-19

## Contexte
Un appel HTTP FinCore dure de quelques centaines de ms à plusieurs secondes.
L'exécuter dans une transaction JPA garde des verrous et une connexion du pool
pendant l'attente, et si le commit échoue après un succès FinCore, les deux
systèmes divergent sans trace exploitable.

## Décision
Toute opération financière suit :
1. **transaction courte** : contrôles, intention enregistrée (`DISBURSING`,
   `payment PENDING`), commit ;
2. **hors transaction** : appel FinCore idempotent (clé déterministe) ;
3. **transaction courte** : résultat appliqué localement, commit.

Un échec entre 2 et 3 laisse un état **intermédiaire rattrapable**, jamais une
perte ni un double.

## Conséquences
- Un processus de reprise relit FinCore par `externalReference` et finalise.
- Un timeout n'est pas un refus : la même clé rend un rejeu sûr.
- Le code est plus explicite (`TransactionTemplate`) qu'un `@Transactional`
  de bout en bout.
