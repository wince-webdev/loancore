# Décisions d'architecture (ADR)

Une ADR = un choix structurant : contexte, décision, conséquences. Format
court, numéroté, jamais réécrit (une décision remplacée est remplacée par une
nouvelle ADR).

| # | Sujet |
|---|---|
| [ADR-001](ADR-001-architecture-modulaire.md) | Architecture en modules métier (package-by-feature) |
| [ADR-002](ADR-002-protocole-trois-temps-fincore.md) | Protocole en 3 temps pour tout appel FinCore |
| [ADR-003](ADR-003-idempotence-et-outbox.md) | Idempotence par clés déterministes et outbox |
| [ADR-004](ADR-004-sous-grand-livre-immuable.md) | Sous-grand-livre immuable et encours dérivé |
| [ADR-005](ADR-005-batchs-idempotents.md) | Batchs quotidiens idempotents par (job, jour) |
| [ADR-006](ADR-006-concurrence-remboursements.md) | Sérialisation des remboursements concurrents |
