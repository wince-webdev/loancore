# LoanCore — Guide détaillé

> Document de travail et de révision. Chaque phase du cahier des charges
> (`CAHIER_DES_CHARGES - LoanCore.md`) y est expliquée **pas à pas** :
> ce qu'on fait, pourquoi, comment le vérifier, et quelles commandes lancer.
>
> Convention de lecture : **RG** = règle de gestion, **CA** = critère
> d'acceptation testable, **F** = fonctionnalité.

---

## Phase L0 — Extension de FinCore (API interne)

### 1. Objectif

LoanCore (le futur moteur de crédit) ne peut pas manipuler d'argent
directement : le grand livre appartient à **FinCore**. La phase L0 ajoute
donc à FinCore une **API interne** réservée au rôle technique `SERVICE`,
que LoanCore appellera pour :

- débiter/créditer des comptes (décaissement, remboursement, annulation) ;
- lire l'identité/KYC d'un client ;
- lire l'état d'un compte ;
- récupérer des indicateurs de comportement calculés depuis le grand livre.

Le point clé : **aucune écriture comptable n'est inventée côté LoanCore**.
FinCore reste le seul propriétaire du grand livre et des soldes.

### 2. Ce qui a été livré

| Élément | Fichier / table | Rôle |
|---|---|---|
| Nouveaux rôles | `identity/domain/Role.java` + migration V11 | `LOAN_OFFICER`, `CREDIT_MANAGER`, `COLLECTOR`, `SERVICE` |
| Utilisateurs de démo | `V11__phase_loancore_integration.sql` | officer/manager/collector/service |
| Comptes système de prêt | `account/domain/SystemCode.java` + V11 | 5 codes × 3 devises = 15 comptes |
| Types de transaction | `ledger/domain/TransactionType.java` + V11 | `LOAN_DISBURSEMENT`, `LOAN_REPAYMENT`, `LOAN_REVERSAL` |
| Référence externe | `FinancialTransaction.externalReference` + index unique partiel | clé de réconciliation LoanCore ↔ FinCore |
| DTO internes | `internal/api/Internal*` | contrat JSON stable |
| Service de posting | `internal/application/InternalPostingService.java` | validation + idempotence + grand livre |
| Service de lecture | `internal/application/InternalQueryService.java` | client, compte, behavior-summary |
| Contrôleur interne | `internal/api/InternalController.java` | routes `/api/v1/internal/**`, rôle `SERVICE` |
| Tests | `internal/api/InternalEndpointTest.java` | CA-L0-01, CA-L0-02 + cas métier |

### 3. Contrat de l'API interne

Toutes les routes exigent un JWT **FinCore** avec le rôle `SERVICE`.
Un jeton `CUSTOMER` reçoit `403 ACCESS_DENIED` (CA-L0-02).

#### 3.1 Créer un posting — `POST /api/v1/internal/postings`

En-têtes :

```
Authorization: Bearer <jwt SERVICE>
Idempotency-Key: <chaîne unique, ≤ 64 caractères>
Content-Type: application/json
```

Corps (exemple du cahier, 3 écritures équilibrées) :

```json
{
  "type": "LOAN_DISBURSEMENT",
  "externalReference": "LOAN-2026-000045:DISB",
  "description": "Décaissement prêt LN-2026-000045",
  "entries": [
    { "account": { "systemCode": "LOAN_PORTFOLIO" }, "direction": "DEBIT",  "amount": 1000000, "currency": "XOF" },
    { "account": { "id": "5f1c..." },                 "direction": "CREDIT", "amount": 990000,  "currency": "XOF" },
    { "account": { "systemCode": "LOAN_FEE_INCOME" }, "direction": "CREDIT", "amount": 10000,   "currency": "XOF" }
  ]
}
```

Réponse `201 Created` :

```json
{
  "postingId": "uuid",
  "externalReference": "LOAN-2026-000045:DISB",
  "type": "LOAN_DISBURSEMENT",
  "status": "COMPLETED",
  "amount": 1000000,
  "currency": "XOF",
  "createdAt": "2026-12-03T10:15:30Z"
}
```

Règles appliquées (dans cet ordre) :

1. **Type en liste blanche** (`LOAN_DISBURSEMENT`, `LOAN_REPAYMENT`,
   `LOAN_REVERSAL`) sinon `400 VALIDATION_FAILED` (RG-L0-04).
2. **Comptes** résolus par `id` ou `systemCode` + devise ; inconnus →
   `404 RESOURCE_NOT_FOUND`.
3. **Compte ACTIVE** : `FROZEN` ou `CLOSED` → `409 ACCOUNT_NOT_ACTIVE`.
4. **Une seule devise** par posting ; sinon `400`.
5. **Σ DEBIT = Σ CREDIT**, vérifié *avant* toute écriture ; sinon `400`
   (et aucune écriture n'est laissée — CA-L0-01).
6. **Solde client suffisant** sur chaque compte client débité ; sinon
   `422 INSUFFICIENT_FUNDS` (RG-L0-04).
7. **Écriture au grand livre** via `LedgerService.apply` : transaction +
   écritures + soldes + chaînage de hachage, dans une seule transaction SQL.
8. **Idempotence** : une même `Idempotency-Key` + même corps renvoie la
   réponse initiale ; une même clé + corps différent → `422
   IDEMPOTENCY_KEY_REUSED`.

> **Pourquoi vérifier l'équilibre avant `LedgerService` ?**
> `LedgerService` lève `LEDGER_UNBALANCED` (500) car c'est une anomalie
> *interne*. Or un posting LoanCore déséquilibré est une **erreur d'appel**
> → 400. On pré-valide donc pour renvoyer le bon code HTTP, tout en
> conservant la sécurité du grand livre (double contrôle).

#### 3.2 Retrouver un posting — `GET /api/v1/internal/postings?externalReference=`

Sert à la réconciliation : LoanCore peut savoir si un décaissement a déjà
été posté (RG-L0-05). Réponse `200` avec le même DTO, `404` si inconnu.

#### 3.3 Lire un client — `GET /api/v1/internal/customers/{id}`

Renvoie identité, date de naissance, niveau KYC, statut, indicateur
`adult`. **Aucun numéro de pièce d'identité** n'est exposé (RG-L0-06).

#### 3.4 Lire un compte — `GET /api/v1/internal/accounts/{id}`

Renvoie `status`, `currency`, `balance`, `customerId`, `accountNumber`,
`kind`, `systemCode`, `openedAt` (RG-L0-08).

#### 3.5 Comportement — `GET /api/v1/internal/accounts/{id}/behavior-summary?months=6`

Renvoie (RG-L0-07) :

| Champ | Calcul |
|---|---|
| `accountAgeMonths` | mois entre `openedAt` et aujourd'hui (fuseau `Africa/Porto-Novo`) |
| `averageDailyBalance` | moyenne du solde de fin de journée sur la fenêtre |
| `totalCredits` | somme des crédits du grand livre sur la fenêtre |
| `monthsWithRecurringCredit` | nombre de mois avec au moins un crédit |
| `creditsRegularity` | écart-type relatif (coefficient de variation) des crédits mensuels ; `0` = régulier, `1` = aucune entrée |
| `insufficientFundsRefusals` | nombre de refus `INSUFFICIENT_FUNDS` sur la période, lu dans `audit_log` |

Tout est **calculé depuis le grand livre et l'audit**, jamais déclaré par le
client : c'est ce qui rend le scoring de LoanCore difficile à frauder.

### 4. Décisions techniques (à savoir expliquer en entretien)

- **Idempotence** : on réutilise `IdempotencyService` (table
  `idempotency_record`, clé unique `(user_id, idempotency_key)`, TTL 24 h).
  `begin` → `IN_PROGRESS`, `complete` → `COMPLETED` + corps de réponse,
  `fail` → suppression pour autoriser un retry propre.
- **Verrou pessimiste** : `LedgerService.lockAccounts` fait
  `SELECT … FOR UPDATE` dans l'ordre croissant des UUID, ce qui évite les
  interblocages et garantit que le contrôle de solde reste vrai jusqu'au
  commit (RG-LED-06).
- **Référence externe unique** : index unique **partiel**
  (`WHERE external_reference IS NOT NULL`) pour ne pas gêner les anciennes
  transactions FinCore qui n'en ont pas.
- **Pas de plafonds** : les types de prêt ne passent pas par `LimitService`
  (RG-L0-04), mais le contrôle de solde client s'applique toujours.
- **Audit** : chaque appel interne est journalisé (`INTERNAL_POSTING`,
  `INTERNAL_READ_*`) avec l'identité `SERVICE` et le `correlationId`.
- **Erreurs RFC 9457** : `FinCoreException` + `ErrorCode` produisent
  `application/problem+json` avec `type`, `title`, `status`, `detail`,
  `instance`, `code`, `traceId`.

### 5. Commandes utiles (Windows / PowerShell)

Toutes les commandes se lancent depuis `C:\laragon\www\wince\JAVA\fincore`.

| Commande | Ce qu'elle fait | Pourquoi c'est important |
|---|---|---|
| `.\mvnw.cmd -q -DskipTests compile` | compile le code principal | détecte les erreurs de type/import sans lancer les tests ; rapide |
| `.\mvnw.cmd -q -DskipTests test-compile` | compile aussi les tests | vérifie que les tests compilent avant d'attendre Docker/PostgreSQL |
| `.\mvnw.cmd -q -Dtest=InternalEndpointTest test` | lance uniquement les tests L0 | cible la phase en cours, feedback rapide |
| `.\mvnw.cmd -q test` | lance toute la suite | non-régression complète avant commit |
| `docker version` | vérifie client + démon Docker | Testcontainers a besoin du **démon**, pas seulement du client |
| `docker info` | diagnostique le démon | « Docker Desktop is unable to start » = tests d'intégration bloqués |
| `git status` | voit les fichiers modifiés | évite de committer des fichiers générés (`target/`) |
| `git diff` | relit les changements | relecture avant commit |

> **Important** : les tests d'intégration utilisent **Testcontainers**
> (PostgreSQL 17 jetable). Ils échouent si Docker Desktop n'est pas démarré.
> Ce n'est pas un échec du code : c'est l'environnement d'exécution.

### 6. Tests L0

Fichier : `src/test/java/com/wince/fincore/internal/api/InternalEndpointTest.java`

| Test | Ce qu'il prouve |
|---|---|
| `ca_l0_01_unbalanced_posting_is_rejected_without_writes` | posting déséquilibré → 400 + aucune transaction/écriture/solde modifié |
| `ca_l0_01_replay_same_idempotency_key_returns_initial_response` | rejeu même clé → même `postingId`, une seule écriture |
| `ca_l0_02_customer_token_on_internal_route_is_forbidden` | jeton `CUSTOMER` → 403 `ACCESS_DENIED` |
| `disbursement_credits_client_and_debits_loan_portfolio` | décaissement : portefeuille débité, client crédité |
| `repayment_above_balance_is_rejected_422` | découvert interdit → 422 `INSUFFICIENT_FUNDS` |
| `frozen_client_account_is_rejected_409` | compte gelé → 409 `ACCOUNT_NOT_ACTIVE` |
| `type_outside_whitelist_is_rejected_400` | type hors liste blanche → 400 |
| `posting_by_external_reference_is_retrievable` | réconciliation par référence externe |
| `behavior_summary_returns_ledger_metrics` | indicateurs calculés depuis le grand livre |

État actuel : **tout est vert** (Docker Desktop opérationnel).

- `compile` : **OK** ;
- `test-compile` : **OK** ;
- tests L0 `InternalEndpointTest` : **9/9 verts** ;
- suite complète `.\mvnw.cmd verify` : **140 tests, 0 échec, BUILD SUCCESS**.

Pour rejouer :

```powershell
cd C:\laragon\www\wince\JAVA\fincore
docker info
.\mvnw.cmd -q -Dtest=InternalEndpointTest test   # cible la phase L0
.\mvnw.cmd verify                                # non-régression complète + JaCoCo
```

### 6.1 Pièges rencontrés (et corrections)

Ces deux bugs ont été découverts **en exécutant réellement** les tests
d'intégration sur PostgreSQL (Testcontainers) — ils n'apparaissaient pas à la
compilation. C'est exactement le genre de chose à savoir raconter en entretien.

**Piège 1 — `value too long for type character varying(20)`.**

La migration `V11` insère les 5 comptes système × 3 devises. Or
`LOAN_INSURANCE_PAYABLE` fait **22 caractères**, alors que `account.system_code`
était `VARCHAR(20)` (migration `V4`). Flyway échoue, le contexte Spring ne
démarre pas, et **les 9 tests** tombent en cascade avec
`Failed to load ApplicationContext`.

- *Diagnostic* : lire `target/surefire-reports/*.txt` et chercher
  `Caused by` / `SQL State`. Ici `SQL State 22001` + `Line 65` de V11.
- *Correction* : élargir la colonne avant l'insertion :
  `ALTER TABLE account ALTER COLUMN system_code TYPE VARCHAR(30);`.
  (V11 n'avait jamais été appliquée avec succès — Flyway la rejoue depuis zéro
  et annule tout en cas d'échec, donc la modifier est sûr.)

**Piège 2 — `could not determine data type of parameter $5`.**

`AuditLogRepository.search` contient des filtres optionnels
`(:from IS NULL OR a.occurredAt >= :from)`. Sous **Hibernate 7** (Spring Boot 4),
la partie `:from IS NULL` produit un paramètre **non typé** ; PostgreSQL refuse
(driver JDBC) car il ne sait pas à quel type le comparer.

- *Correction* : remplacer le test « IS NULL » par un `COALESCE` qui **prête**
  son type au paramètre grâce à la colonne voisine :
  `a.occurredAt >= COALESCE(:from, a.occurredAt)`. Si `:from` est null, la
  condition devient `a.occurredAt >= a.occurredAt` (toujours vrai) : même
  sémantique de filtre optionnel, mais type résolu.

> **À retenir** : un échec « ApplicationContext failure » n'est presque jamais
> un bug du test lui-même — c'est Flyway, un bean, ou une config. Toujours lire
> la **première** `Caused by` dans le rapport Surefire.

### 7. Checklist de sortie de phase L0

- [x] Rôles `LOAN_OFFICER`, `CREDIT_MANAGER`, `COLLECTOR`, `SERVICE`
- [x] Seed des 4 utilisateurs de démonstration
- [x] 5 comptes système de prêt × 3 devises
- [x] 3 types de transaction + liste blanche
- [x] `external_reference` + index unique partiel
- [x] `POST /internal/postings` idempotent, équilibré, contrôlé
- [x] `GET /internal/postings?externalReference=`
- [x] `GET /internal/customers/{id}`
- [x] `GET /internal/accounts/{id}`
- [x] `GET /internal/accounts/{id}/behavior-summary`
- [x] Audit de tous les appels internes (rôle `SERVICE`)
- [x] Tests CA-L0-01 / CA-L0-02 écrits
- [x] Tests exécutés au vert (Docker opérationnel — 9/9, puis `verify` 140/140)
