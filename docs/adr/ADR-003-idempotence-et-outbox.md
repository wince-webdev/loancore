# ADR-003 — Idempotence par clés déterministes et outbox transactionnelle

- **Statut** : accepté
- **Date** : 2026-12-19

## Contexte
Les réseaux perdent des réponses : un client peut rejouer une requête, un
timeout peut cacher une exécution réussie. Les notifications ne doivent pas
être perdues si l'application redémarre entre l'action et l'envoi.

## Décision
- Chaque POST financier exige une `Idempotency-Key` unique en base ; l'appel
  FinCore utilise une clé **déterministe** dérivée de l'identifiant local
  (`lc-rep-{paymentId}`, `lc-rev-{paymentId}`, `lc-ear-{paymentId}`).
- Les notifications sont écrites dans `outbox_event` **dans la même
  transaction** que l'action métier, puis envoyées par un relais qui les
  marque `SENT` (rejeu en cas de panne).

## Conséquences
- Rejouer une requête = une seule exécution FinCore, une seule allocation.
- Une panne de notification n'interrompt jamais le métier (CA-NTF-01).
- La déduplication des relances est garantie par un index unique partiel.
