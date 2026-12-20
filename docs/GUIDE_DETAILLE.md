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

---

## Phase L1 — Squelette, sécurité JWT, socle technique

### 1. Objectif
Démarrer LoanCore comme service Spring Boot 4 autonome qui **valide** les JWT émis par FinCore (il n'émet jamais de jeton), avec Flyway seul propriétaire du schéma et un premier test de sécurité vert.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Squelette Boot 4.1.2 / Java 25 | `pom.xml`, `LoanCoreApplication.java` | même stack que FinCore |
| Resource Server JWT | `shared/infrastructure/JwtConfig.java`, `SecurityConfig.java` | signature HS256 partagée, claim `role` → `ROLE_*`, 401/403 en `problem+json` |
| Socle | `shared/domain/{Money,Rate,Currency,ErrorCode,LoanCoreException}.java`, `ClockConfig`, `CorrelationIdFilter`, `GlobalExceptionHandler` | argent en `BigDecimal`, erreurs RFC 9457 |
| Flyway V1 | `db/migration/V1__init_technical_schema.sql` | tables transverses : `job_run`, `idempotency_record`, `outbox_event`, `audit_log` |
| Docker | `Dockerfile`, `docker-compose.yml`, `.env.example` | FinCore + 2 bases + LoanCore (8081) |

### 3. Vérifier
```powershell
docker info
.\mvnw.cmd verify   # SecurityRulesTest : health public, 401 sans jeton, 403 non, jeton falsifié rejeté
```

### 4. Pièges
- Spring Security 7 : déclarer explicitement `jwt(...)` sur le resource server, sinon `Jwt and Opaque Token are the only supported formats`.
- `ddl-auto: validate` : toute entité JPA sans table Flyway correspondante fait échouer le démarrage (utile, mais à connaître).

---

## Phase L2 — Produits + simulation et mathématiques financières

### 1. Objectif
Catalogue de produits versionné (RG-PRD-01/02) et moteur de simulation **exact au franc près** : 3 modes d'amortissement, différé, frais clampés, assurance, TEG par bisection, plafond d'usure — chaque formule écrite d'abord dans `docs/FORMULES.md`, puis testée avec les vecteurs CA-SIM-01..04.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V3 + seed | `db/migration/V3__create_product_tables.sql` | `loan_product` (unique `code+valid_from`), `system_param`, 4 produits de l'annexe A, `usury_rate_cap = 0.30` (démonstration) |
| Calculateur pur | `simulation/service/AmortizationCalculator.java` | annuité/capital constant/in fine, différé, clamp des frais, dates ancrées, TEG bisection |
| Service | `simulation/service/SimulationService.java` | résolution produit/explicite, bornes CA-PRD-01, usure RG-SIM-07 |
| Produits | `product/application/ProductService.java`, `product/api/{ProductController,AdminProductController,ProductDtos}.java` | GET `/api/v1/products` ; POST/PUT `/api/v1/admin/products` ADMIN, modification = nouvelle version |
| Simulation API | `simulation/api/SimulationController.java` | POST `/api/v1/simulations` + `/compare` (max 3) |
| Formules | `docs/FORMULES.md` | toutes les formules + exemple chiffré à la main (3 mois) |
| Paramètres | `admin/domain/SystemParam.java`, `admin/infrastructure/SystemParamRepository.java` | lecture des paramètres système |

### 3. Points clés à savoir expliquer
- **Dernière échéance ajustée** : Σ capital = principal exactement, jamais d'écart d'arrondi perdu (RG-SIM-03, testé sur 200 combinaisons).
- **TEG ≠ taux nominal** : même sans frais, TEG = (1+i)^12 − 1 = 12,68 % pour 12 % nominal (taux *effectif* annuel). Avec frais 1 % + assurance 0,6 % : ≈ 16,06 % (CA-SIM-02).
- Les frais de dossier ne sont **pas** une échéance : déduits du net versé au client, ils entrent dans le TEG via `P − frais`.
- Dates depuis l'ancre : `firstDueDate.plusMonths(k)` — 31 janv. → 28 févr. → **31 mars** (ne pas enchaîner les `plusMonths`).

### 4. Commandes
```powershell
docker info                                   # Testcontainers a besoin du démon Docker
.\mvnw.cmd -q -Dtest=AmortizationCalculatorTest test   # CA-SIM-01..04 (unitaire, rapide)
.\mvnw.cmd verify                             # tout : 25 tests (unitaire + Testcontainers + MockMvc)
```

### 5. Tests L2
- `AmortizationCalculatorTest` (8) : CA-SIM-01 (annuité 88 849, Σ intérêts 66 186), CA-SIM-02 (TEG ≈ 16,06 %, PV de contrôle = 990 000), CA-SIM-03 (200 combinaisons, Σ capital exact), CA-SIM-04 (fin de mois + bissextile), capital constant, bullet, différé, clamp des frais.
- `SimulationAndProductsApiTest` (6) : seed visible via l'API, simulation par produit, `AMOUNT_OUT_OF_RANGE`/`TERM_OUT_OF_RANGE`, `USURY_CAP_EXCEEDED` (422), compare ≤ 3, ADMIN crée / CUSTOMER 403.

### 6. Pièges rencontrés
1. **Contexte Spring cassé par un repo L3 préexistant** : `LoanApplicationRepository.findByStatusAndRecent` utilisait `la.created_at` (colonne SQL, pas un attribut JPQL) et `CURRENT_DATE() - 30` invalide → *tous* les tests d'intégration échouaient au chargement du contexte. Corrigé en `la.createdAt >= :since` (paramètre `LocalDateTime`). À retenir : lire le **premier** `Caused by` dans `target/surefire-reports/*.txt`.
2. **Deux attentes de test fausses, code juste** : TEG sans frais = 12,68 % (effectif) et non 12 % ; dernier intérêt en capital constant = 100 (10 000 × 1 %) et non 10. Toujours recalculer à la main avant de « corriger » le code.
3. `@Valid` sur `List<>` déprécié (HV000271) → `List<@Valid SimulationRequest>`.

### 7. Questions d'entretien
- *Pourquoi la dernière échéance est-elle ajustée ?* Pour que Σ capital = principal au franc près malgré les arrondis mensuels.
- *Comment calculez-vous le TEG ?* Bisection sur le taux mensuel qui actualise les échéances au net perçu (P − frais), puis (1+r)^12 − 1.
- *Pourquoi un produit modifié crée-t-il une nouvelle ligne ?* Les prêts déjà accordés gardent leurs conditions d'origine ; l'historique reste traçable.

### 8. État de sortie L2
- [x] Produits seedés (annexe A) + `system_param` (usure démo 0.30)
- [x] Simulation 3 modes + différé + frais clampés + assurance, TEG bisection, usure
- [x] Endpoints du catalogue §9 sous `/api/v1`, DTO `record`, erreurs RFC 9457
- [x] CA-SIM-01..04 verts — `docs/FORMULES.md` à jour
- [x] `./mvnw verify` : **25/25 tests, BUILD SUCCESS**

> Reste pour L3 : refonte complète du module `application` (encore un squelette non testé : scoring codé en dur, `==` sur les statuts, pas de service ni de DTO). La migration `loan_product` est en place pour les vérifications de bornes/KYC à la création de demande.

---

## Phase L3 — Demande de crédit et workflow

### 1. Objectif
Refondre le module `application` en un vrai workflow : brouillon → soumission (instantané KYC figé depuis FinCore) → revue → décision à quatre yeux, avec pièces jointes hachées SHA-256 et machine à états impossible à contourner.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V4 | `db/migration/V4__create_application_workflow_tables.sql` | `loan_application` conforme §7.2 (UUID, `NUMERIC(19,4)`, statuts par CHECK), `application_document`, `scoring_result` immuable (trigger), index partiel « une demande active par produit » |
| Machine à états | `application/domain/ApplicationStatus.java` | transitions autorisées uniquement ; sinon `ILLEGAL_STATE_TRANSITION` (409) |
| Workflow | `application/application/ApplicationService.java` | création/édition, documents, soumission, revue, complément, préparation, décision, expiration 15 j |
| Intégration FinCore | `integration/domain/CoreBankingGateway.java` + `integration/infrastructure/{HttpCoreBankingGateway,ServiceTokenProvider,FinCoreRestClientConfig}.java` | port + adaptateur `RestClient` (timeouts 2s/5s), jeton SERVICE par login `/api/v1/auth/login` mis en cache |
| Audit | `compliance/.../AuditWriter.java` | chaque action du workflow journalisée dans la même transaction |
| API | `application/api/{ApplicationController,ApplicationDtos}.java` | `/api/v1/applications` (§9), rôles par `@PreAuthorize`, client tiré du JWT `sub` |

### 3. Règles appliquées, point par point
- **RG-APP-01** : comptes vérifiés via FinCore (propriétaire = client, `ACTIVE`, devise = produit) à la création si renseignés, obligatoirement à la soumission.
- **RG-APP-02** : à la soumission, instantané KYC + date de naissance figés depuis FinCore ; dossier non modifiable ensuite (sauf NEEDS_INFO).
- **RG-APP-03** : PDF/JPEG/PNG, 5 Mo max, SHA-256 calculé par le serveur, fichier stocké sous `storage/documents/{id}/`.
- **RG-APP-05** : `prepared_by ≠ decided_by` (décideur ≠ préparateur) → `403 SEPARATION_OF_DUTIES_VIOLATION` ; montant > `supervisor_threshold_amount` (5 000 000) → `CREDIT_MANAGER` exigé (`403 SUPERVISOR_APPROVAL_REQUIRED`).
- **RG-APP-06/07** : refus motivé obligatoire (DTO + service + CHECK base) ; NEEDS_INFO > 15 jours → `EXPIRED` (scheduler quotidien idempotent).
- **RG-APP-08** : une demande active par client/produit (contrôle service + index partiel en base).
- **RG-INT-04** : aucun appel FinCore dans une transaction ouverte — lectures hors transaction, écritures en `TransactionTemplate`.

### 4. Pièges rencontrés
1. **`CHAR(64)` vs `varchar`** : Hibernate (`ddl-auto: validate`) refuse `String` pour une colonne `CHAR`. → `VARCHAR(64)` + CHECK regex hexadécimal dans la migration.
2. **JSONB en `String`** : sans `@JdbcTypeCode(SqlTypes.JSON)`, PostgreSQL refuse `character varying → jsonb` (« column details is of type jsonb »). → annotation sur `AuditLog.details` et les 3 champs de `ScoringResult`.
3. **Rejet sans motif → 500** : l'@AssertTrue sur le record n'a pas été déclenché ; la contrainte CHECK a pris le relais en 500. → triple garde DTO + service + base, le service renvoie proprement 400.
4. **request-info depuis SUBMITTED** : la machine à états ne l'autorisait pas (seulement depuis UNDER_REVIEW). → transition `SUBMITTED → NEEDS_INFO` ajoutée (l'officier peut demander un complément dès la file).

### 5. Tests L3 (14 nouveaux)
- `ApplicationStatusTest` (3, unitaire) : transitions légales/illégales, ensemble actif = index partiel.
- `ApplicationWorkflowApiTest` (11, Testcontainers + faux FinCore `@Primary`) : brouillon→soumission+snapshot, non-propriétaire → 404, KYC insuffisant → 422, montant hors bornes, compte d'autrui, documents (SHA-256 vérifié, 6 Mo et `.exe` refusés — **CA-APP-03**), doublon actif → 409, **CA-APP-01** quatre-yeux, **CA-APP-02** seuil superviseur (6 000 000), refus motivé, aller-retour NEEDS_INFO + expiration.

### 6. Vérifier
```powershell
docker info
.\mvnw.cmd verify   # 39 tests : L2 (14) + sécurité/socle (11) + L3 (14)
```

### 7. État de sortie L3
- [x] Workflow complet testé de bout en bout via l'API
- [x] `applyScoringOutcome()` prêt pour brancher le moteur en L4 (SUBMITTED → SCORED → APPROVED/AUTO_REJECTED/UNDER_REVIEW)
- [x] `./mvnw verify` : **39/39, BUILD SUCCESS**

> Non fait volontairement : le scoring automatique et le endpoint `rescore` (phase L4, F-L5) ; la résilience complète du client FinCore retry/circuit-breaker (L5, F-L11) ; l'obligation de pièces par produit (RG-APP-03, liste par produit non spécifiée en annexe — à définir en L4 avec le scoring).

---

## Phase L4 — Scoring explicable

### 1. Objectif
Brancher le vrai moteur de décision à la soumission : knock-outs, grille versionnée sur 1000 points (annexe B), recommandation argumentée, contre-proposition de montant, mode dégradé si FinCore tombe — le tout persistant un résultat immuable et rejouable.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V5 | `db/migration/V5__create_scorecard_tables.sql` | `scorecard_version` + grille v1 JSON seedée (ACTIVE) |
| Port comportement | `integration/.../HttpCoreBankingGateway.java` (+ `behaviorSummary`) | `GET /internal/accounts/{id}/behavior-summary?months=6` |
| Facteurs Strategy | `scoring/domain/{ScoringFactor,ScoringFactors,FactorCode,ScoringInputs,FactorEvaluation,ScorecardDefinition}.java` | 11 facteurs, bandes lues depuis le JSON de la version active |
| Moteur | `scoring/service/{ScoringEngine,KnockoutEvaluator}.java` | KO d'abord, grade A–E, recommandation, motifs ordonnés, dégradé |
| Service | `scoring/service/ScoringService.java` | entrées (demande+simulation+FinCore), DTI, montant éligible dichotomique, persistance immuable, transitions SUBMITTED→SCORED→cible |
| Grilles admin | `scoring/application/ScorecardService.java`, `scoring/api/ScorecardController.java` | GET/POST `/api/v1/admin/scorecards`, POST `/{id}/activate` (ADMIN) |
| Rescore | `ApplicationController.rescore` | POST `/api/v1/applications/{id}/rescore` : nouveau résultat, ancien intact |
| Doc | `docs/SCORING.md`, `docs/FORMULES.md` §10 | grille, KO, DTI, dégradé, exemples |

### 3. À savoir expliquer
- **Déterminisme** : le moteur est pur (entrées typées → outcome) ; les tests rejouent 15+ profils et vérifient l'identité de deux exécutions (CA-SCO-01/02).
- **Pattern Strategy** : un facteur = une classe ; ajouter un facteur ne touche ni le moteur ni les autres (RG-SCO-09). Les points viennent du JSON versionné, pas du code.
- **Dégradé ≠ rejeté** : sans FinCore, les 5 facteurs comportementaux sont `UNAVAILABLE`, la recommandation est forcée en revue manuelle avec `DEGRADED-FINCORE` (RG-SCO-08).
- **Contre-proposition** : si le montant dépasse la capacité (DTI > 33 % au pas de 10 000), `max_eligible_amount` est calculé par dichotomie et le motif `COUNTER_PROPOSAL` est émis (CA-SCO-04).

### 4. Pièges rencontrés
1. **`setScale(4)` sans mode d'arrondi** dans l'affichage des valeurs de facteurs → `ArithmeticException: Rounding necessary`, rattrapée silencieusement par le filet « scoring en échec » (dossiers restés SUBMITTED). Diagnostic via le log WARN du service. → `setScale(4, HALF_UP)`. Leçon : un filet qui avale les exceptions doit toujours logger — c'est lui qui a permis le diagnostic.
2. **« INFORMEL » contient « FORMEL »** : le mapping emploi classait les informels en indépendants formels (+25 pts). → tester `INFORMEL` en premier.
3. **DTO grille en `String`** : le client envoie un objet JSON, pas une chaîne échapée → 400. → le DTO admin accepte un `JsonNode`.

### 5. Vérifier
```powershell
docker info
.\mvnw.cmd verify   # 63 tests : +18 moteur (CA-SCO-01/02) +6 API scoring (CA-SCO-03/04, dégradé, KO âge)
```

### 6. État de sortie L4
- [x] Scoring automatique à la soumission, résultat immuable, rescore rejouable
- [x] Grille versionnée seedée + admin (activation sans réécriture des anciens résultats)
- [x] `./mvnw verify` : **63/63, BUILD SUCCESS**

> Reporté : `KO-ACTIVE-DEFAULT`/`KO-DPD` et le facteur historique réels (besoin des prêts, L6) ; pièces obligatoires par produit (non spécifiées au cahier) ; résilience complète FinCore (L5).

---

## Phase L5 — Contrat, signature, décaissement orchestré + résilience

### 1. Objectif
De l'approbation au premier franc décaissé : générer un contrat PDF immuable (SHA-256, valable 7 jours), le faire signer par le client à code de confirmation, puis orchestrer le décaissement côté FinCore **sans jamais risquer un double débit** — même en cas de timeout après exécution, de panne réseau ou de redémarrage en plein vol. Le tout testé en injection de pannes (WireMock + faussaire FinCore).

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V6 | `db/migration/V6__create_loan_tables.sql` | `loan` (@Version optimiste), `repayment_installment`, `loan_ledger_entry` (trigger anti-UPDATE/DELETE) |
| Port origination | `application/application/LoanOriginationPort.java` | `createFromApproval(application, product)` — appelé par la décision manuelle **et** l'auto-approbation du scoring |
| Entités prêt | `loan/domain/{Loan,RepaymentInstallment,LoanLedgerEntry}.java` | 10 statuts, échéancier persisté, sous-grand-livre immuable |
| Service prêt | `loan/application/LoanService.java` | origination (conditions figées du produit + décision), contrat PDF à l'approbation, lectures avec appartenance §6 |
| Contrat PDF | `contract/application/ContractPdfService.java` | OpenPDF + SHA-256, empreinte stockée sur `loan` |
| Décaissement | `disbursement/application/DisbursementService.java` | signature (code 6 chiffres), protocole 3 temps, retry/reprise/réconciliation, crons (reprise 60 s, réconciliation 02:00) |
| API prêt | `loan/api/LoanController.java` | GET `/loans`, `/{id}`, `/{id}/schedule`, `/{id}/contract.pdf`, POST `/{id}/sign`, `/{id}/disbursement/retry` |
| Résilience | `integration/infrastructure/{CircuitBreaker,HttpCoreBankingGateway}.java` + `CoreBankingBusinessException` | retry 3× backoff sur erreurs techniques **uniquement**, circuit breaker (5 échecs / 30 s), refus métier = définitif |
| Fix scoring | `scoring/service/ScoringService.java` | l'auto-approbation (`AUTO_APPROVE`) crée désormais le prêt via `LoanOriginationPort` — même chemin que `ApplicationService.decide` |
| Tests | `disbursement/.../LoanDisbursementApiTest` (7), `integration/.../HttpGatewayWireMockTest` (3), `CircuitBreakerTest` (2) | CA-DSB-01/02/03, CA-INT-01/02/03 |

### 3. À savoir expliquer
- **Protocole en 3 temps (RG-DSB-03 / RG-INT-04)** : (1) transaction locale `SIGNED → DISBURSING` + commit ; (2) appel HTTP FinCore **hors transaction** avec clé idempotente `loan-{id}-disbursement` ; (3) transaction locale `DISBURSING → ACTIVE` + échéances + écriture `DISBURSEMENT` au sous-grand-livre. **Jamais d'appel HTTP dans une transaction JPA ouverte.**
- **Issue inconnue ≠ refus définitif (RG-DSB-04)** : timeout/5xx → la clé d'idempotence garantit qu'un rejeu ne décaisse jamais deux fois (CA-DSB-01 : « exécuté mais réponse perdue » → `DISBURSING`, reprise = 1 seule exécution FinCore). Un `409 ACCOUNT_NOT_ACTIVE` → `DISBURSEMENT_FAILED` définitif, aucune échéance, relance manuelle par `CREDIT_MANAGER` (CA-DSB-02).
- **Cohérence éventuelle (RG-INT-05)** : un prêt bloqué en `DISBURSING` est rattrapable par `recoverStuckDisbursements()` qui relit FinCore via `GET /internal/postings?externalReference=` et finalise (CA-DSB-03). La réconciliation quotidienne (`reconcileYesterday`) compare montants et lève `RECON_MISMATCH` **sans jamais corriger tout seul** (CA-INT-03).
- **Circuit breaker maison (RG-INT-03)** : 5 échecs consécutifs → ouvert 30 s → échecs rapides `CORE_BANKING_UNAVAILABLE` → demi-ouverture après 30 s → un succès le referme. Testable avec une horloge injectée (`CircuitBreakerTest`).
- **Retry sélectif (RG-INT-02)** : 3 tentatives backoff exponentiel **uniquement** sur erreurs techniques (timeout, 5xx) et **uniquement** pour les appels idempotents ; un `4xx` métier n'est jamais rejoué (`HttpGatewayWireMockTest`).

### 4. Pièges rencontrés
1. **L'auto-approbation ne créait jamais de prêt (bug bloquant)** : `ScoringService` passait la demande en `APPROVED` sans appeler `LoanOriginationPort.createFromApproval` — seul `ApplicationService.decide` (décision manuelle) le faisait. Conséquence : les 7 tests L5 échouaient en `NoSuchElementException` sur `loans.findByApplicationId`. → injecter le port dans `ScoringService` et l'appeler dans `persist()` quand la cible est `APPROVED`, avec le même `product` que la simulation. Leçon : **tout chemin qui atteint `APPROVED` doit passer par la même porte d'origination** — deux chemins, une seule règle.
2. **Variable locale `saved` en double** dans `persist()` (`ScoringResult saved` + `LoanApplication saved`) → `java.lang.Error: Unresolved compilation problem` transformé en 500 par le `GlobalExceptionHandler` (le filet ne distingue pas une `Error` d'une `RuntimeException`, donc le garde-fou « dossier laissé en SUBMITTED » ne s'applique pas). → renommer en `approvedApp`. Leçon : relire la sortie complète de Maven — un `compile` silencieux peut cacher une classe périmée dans `target/`.
3. **Docker à l'arrêt = 7 erreurs trompeuses** : Testcontainers ne trouve pas de daemon → échec de chargement du contexte `IllegalState` pour **toute** la classe de tests, sans rapport avec le code. → `docker info` avant `./mvnw verify` (règle du guide : toujours vérifier le daemon).

### 5. Vérifier
```powershell
docker info                                # daemon requis (Testcontainers)
.\mvnw.cmd verify                          # 75 tests : +7 L5 (CA-DSB-01/02/03, réconciliation) +3 WireMock +2 circuit breaker
```
Scénario couvert par `LoanDisbursementApiTest` : approbation → contrat PDF (hash vérifié) → signature → posting équilibré (débits = crédits = 1 000 000) → 12 échéances (Σ capital = principal) → 1 écriture `DISBURSEMENT` au sous-grand-livre.

### 6. État de sortie L5
- [x] Contrat PDF émis à l'approbation (manuelle **et** automatique), SHA-256, validité 7 j
- [x] Signature + décaissement idempotent en 3 temps, échéancier persisté, sous-grand-livre immuable
- [x] Injection de pannes : timeout après exécution, refus 409, reprise, réconciliation — aucun double décaissement
- [x] Retry/circuit breaker testés (WireMock + horloge contrôlée)
- [x] `./mvnw verify` : **75/75, BUILD SUCCESS**

> Reporté : remboursements, pénalités, rapports, audit de masse (phase L6 MUST) ; recouvrement avancé (L7) ; remboursement anticipé/rééchelonnement (L8).

---

## Phase L6 — Remboursements, retards, pénalités et rapports

### 1. Objectif
Encaisser les remboursements sans jamais débiter deux fois, répartir chaque
franc dans l'ordre contractuel (pénalités → assurance → intérêts → capital),
suivre les retards et les pénalités jour après jour, classer le risque,
provisionner et exposer les indicateurs de pilotage (PAR30/PAR90) — le tout
**rejouable** : relancer une journée ne double ni un prélèvement, ni une
pénalité, ni une relance.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V7 | `db/migration/V7__create_repayment_tables.sql` | `payment`, `collection_attempt`, `risk_snapshot`, taux de provision par classe |
| Allocation | `repayment/domain/{AllocationPlan,AllocationPlanner}.java` | fonction **pure** : échéance la plus ancienne d'abord, puis pénalités → assurance → intérêts → capital, excédent en cascade |
| Encaissement | `repayment/application/RepaymentService.java` | protocole 3 temps, idempotence (`Idempotency-Key`), verrou pessimiste, reprise, clôture + certificat |
| Prélèvement auto | `repayment/application/CollectionService.java` | plan J / J+1 / J+3 / J+7, clé `loan-{id}-inst-{n}-attempt-{k}`, pas de nouvelle tentative tant qu'un paiement est `PENDING` |
| Retards & risque | `reporting/application/RiskService.java` | DPD, classification RG-COL-03, pénalités plafonnées, passage `DEFAULTED` / retour `ACTIVE` |
| Rapports | `reporting/application/ReportingService.java` | portfolio + PAR30/90, aging, provisioning, cashflow, `risk_snapshot` quotidien |
| Exécutions | `batch/**` (`JobRun`, `JobRunService`) | idempotence par `(job_name, business_date)`, `ON CONFLICT DO NOTHING` |
| API | `repayment/api/{RepaymentController,AdminJobController}.java`, `reporting/api/ReportController.java` | remboursement, historique, rapports, relance des jobs |
| Certificat | `contract/application/ContractPdfService#generateBalanceCertificate` | PDF de solde à la clôture (RG-REP-06) |
| Tests | `AllocationPlannerTest` (4), `RepaymentApiTest` (8), `RiskAndReportingApiTest` (7) | CA-REP-01/02/03, CA-COL-01/02, CA-RPT-01 |

### 3. À savoir expliquer
- **Allocation (RG-REP-02)** : on parcourt les échéances par numéro croissant ;
  dans chacune, l'ordre est *pénalités → assurance → intérêts → capital* ;
  l'excédent glisse sur la suivante ; une échéance partiellement servie reste
  `PARTIALLY_PAID`. La formule est une fonction pure, donc testable à la main
  (CA-REP-01) et rejouable à l'identique.
- **Même protocole que le décaissement (RG-INT-04)** : (1) transaction courte
  avec `SELECT … FOR UPDATE` sur le prêt, calcul du plan, `payment PENDING` ;
  (2) appel FinCore **hors transaction** avec une clé déterministe
  (`lc-rep-{paymentId}`) ; (3) transaction courte d'application du plan,
  écritures du sous-grand-livre, clôture éventuelle.
- **Idempotence à deux niveaux** : la clé client (`Idempotency-Key`, unique
  en base) garantit « une requête rejouée = un seul paiement » ; la clé FinCore
  garantit « un rejeu après timeout = un seul débit ». L'état `PENDING` est
  rattrapable par la reprise (`recoverPendingPayments`) qui relit FinCore par
  `externalReference` avant de finaliser (RG-INT-05).
- **Concurrence (RG-REP-07)** : deux remboursements simultanés sont sérialisés
  par le verrou pessimiste (et un verrou applicatif par prêt pour ne pas
  planifier sur un état non encore appliqué) ; CA-REP-02 envoie 20 paiements
  concurrents et vérifie que l'encours baisse exactement du total alloué.
- **Dérivation du capital (RG-REP-05)** : `outstanding_principal` est recalculé
  comme `principal - Σ principal_paid`, jamais décrémenté « à la main ».
- **DPD et classification (RG-COL-01/03)** : DPD = jours depuis la plus
  ancienne échéance non soldée (hors pénalités) ; 0 → `PERFORMING`, 1-30 ?
  `WATCH`, 31-60 → `SUBSTANDARD`, 61-90 → `DOUBTFUL`, > 90 → `LOSS` +
  `DEFAULTED` ; régularisation complète → retour `ACTIVE`.
- **Pénalité (RG-COL-02)** : `échu impayé × taux journalier × jours après
  grâce`, plafonnée à `late_penalty_cap_percent` de l'échu, sans anatocisme.
  La cible est recalculée à chaque exécution : un jour manqué est **rattrapé**
  le lendemain, et un rejeu ne crée rien (le delta est nul).
- **Rapports (RG-RPT-01..06)** : PAR30/90 = encours en risque / encours total ;
  la balance âgée et les provisions par classe sortent des mêmes données ;
  l'instantané quotidien (`UNIQUE (snapshot_date)`) trace l'évolution.
- **Idempotence des batchs (RG-COL-07)** : `job_run` réserve la journée
  (`ON CONFLICT DO NOTHING`) ; en plus, chaque pénalité porte
  `PEN-{échéance}-{date}` et chaque tentative a son créneau unique.

### 4. Pièges rencontrés
1. **`JobRunService.begin` renvoyait « déjà en cours » pour la ligne qu'il venait d'insérer** : la ligne fraîche est `RUNNING`, or tout `RUNNING` était traité comme « une autre instance travaille » → les jobs ne s'exécutaient jamais (7 tests L6 rouges d'un coup). → `tryInsert` renvoie 1 quand *nous* avons réservé la journée : `inserted == 1 → à nous`. Leçon : distinguer « je viens de réserver » de « quelqu'un d'autre a réservé » avec le résultat de l'insertion, pas avec l'état relu.
2. **Pénalité calculée en incréments journaliers** : une exécution isolée n'accumulait qu'un jour, et un jour manqué était perdu. → recalculer la **cible** `échu × taux × jours` et enregistrer le delta (plafonné) : convergence exacte, rattrapage automatique, rejeu neutre.
3. **Le décaissement compte dans le faux FinCore** : les tests de remboursement assermentaient `postingExecutions == 1` alors que la signature en avait déjà produit un. → remettre le compteur à zéro après activation (les postings de décaissement restent dans `requestsByKey`).
4. **Double `save` d'une entité détachée versionnée** : `loan.setStatus(...)` puis `save` sur une instance dont la version a été incrémentée par un premier `save` ignoré → `ObjectOptimisticLockingFailureException`. → regrouper toutes les modifications avant un seul `save` (ou récupérer l'instance renvoyée).
5. **`TRUNCATE` obligatoire dans les tests de rapports** : le trigger d'immuabilité interdit `DELETE` sur `loan_ledger_entry` ; `TRUNCATE TABLE loan, risk_snapshot CASCADE` vide les dépendances sans déclencher de trigger ligne, ce qui rend les agrégats déterministes.

### 5. Vérifier
```powershell
docker info
.\mvnw.cmd verify   # 94 tests : +19 L6 (4 allocation, 8 remboursements, 7 risque/rapports)
```
Scénarios couverts : allocation en cascade (CA-REP-01), 20 paiements
concurrents (CA-REP-02), rejeu de clé (CA-REP-03), timeout après exécution
récupéré sans second débit, 100 jours simulés (CA-COL-01), journée rejouée
(CA-COL-02), PAR30/PAR90/provisions calculés à la main (CA-RPT-01).

### 6. État de sortie L6
- [x] Remboursement manuel idempotent, allocation ordonnée, sous-grand-livre et clôture avec certificat
- [x] Prélèvement automatique J/J+1/J+3/J+7 et protection contre un double débit en cas d'issue inconnue
- [x] DPD, classification, pénalités plafonnées et rapports de base, tous rejouables
- [x] Scoring : `KO-ACTIVE-DEFAULT`, `KO-DPD` et l'historique sont désormais réels, **limités aux prêts du demandeur**
- [x] `.\mvnw.cmd verify` : **94/94, BUILD SUCCESS**

> Reporté : recouvrement avancé (tâches assignées, promesses de paiement,
> relances outbox, passage en perte) → L7 ; remboursement anticipé,
> rééchelonnement et contre-passation → L8 ; courus d'intérêts et
> provisionnement comptabilisés dans FinCore (COULD) → L9.

---

## Phase L8 — Remboursement anticipé et rééchelonnement

### 1. Objectif
Permettre au client de solder un prêt avant terme (avec un devis exact) ou de
rembourser une partie en choisissant de raccourcir la durée ou d'alléger la
mensualité ; permettre au CREDIT_MANAGER de rééchelonner un prêt en retard.
Le tout sans jamais fausser l'historique déjà payé ni l'invariant
`encours = capital - Σ capital remboursé`.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V9 | `db/migration/V9__create_early_repayment_tables.sql` | `loan.restructured`, `early_repayment` (1 ligne par paiement), `loan_reschedule` |
| Devis de solde | `repayment/application/EarlyRepaymentService#computeQuote` | capital + intérêts courus 30/360 + pénalités + indemnité plafonnée (RG-EAR-01) |
| Remboursement total | `EarlyRepaymentService#finalizeFull` | posting équilibré, échéances futures annulées, clôture + certificat (RG-EAR-02) |
| Remboursement partiel | `EarlyRepaymentService#applyScheduleAdjustment` | allocation normale puis recalcul du reste, `REDUCE_TERM` / `REDUCE_INSTALLMENT` (RG-EAR-03) |
| Rééchelonnement | `EarlyRepaymentService#reschedule` | motif obligatoire, allongement, nouveau taux, `RESCHEDULED → ACTIVE`, `restructured` (RG-RES-01) |
| Certificat partagé | `contract/application/LoanCertificateService` | même chemin PDF pour clôture standard et anticipée |
| API | `repayment/api/EarlyRepaymentController.java` | `GET /payoff-quote`, `POST /early-repayment`, `POST /reschedule` |
| Rapports | `ReportingService.PortfolioReport#restructuredLoans` | prêts rééchelonnés comptés dans le pilotage |
| Tests | `EarlyRepaymentApiTest` (6), `EarlyRepaymentServiceTest` (1) | CA-EAR-01/02, RG-EAR-02/03, RG-RES-01 |

### 3. À savoir expliquer
- **Devis de solde (RG-EAR-01)** : `capital restant + intérêts courus + pénalités + indemnité`.
  Les intérêts courus courent depuis la dernière date d'échéance sur la base
  **30/360** (chaque mois = 30 jours, le 31 ramené au 30) : c'est la convention
  des crédits à échéances mensuelles. L'indemnité = `taux produit × capital`,
  **plafonnée aux intérêts restants** du contrat (jamais plus que ce que la
  banque aurait gagné).
- **Total = clôture (RG-EAR-02)** : l'échéancier est « annulé » en marquant chaque
  échéance entièrement payée (intérêts non courus abandonnés), une écriture
  `PRINCIPAL_PAYMENT` par échéance décrémente le sous-grand-livre jusqu'à 0,
  plus une écriture d'intérêts courus et une d'indemnité (`FEE`). Le certificat
  de solde est émis, le client notifié.
- **Partiel (RG-EAR-03)** : on réutilise l'allocation normale (même protocole
  3 temps), puis on recalcule les échéances **non soldées** sur le capital
  restant. Les échéances déjà payées ne sont jamais touchées ; le dû recalculé
  est `payé + nouvelle part` (`due = paid + part`), donc l'historique reste vrai.
  Une ligne `early_repayment` unique par paiement rend le recalcul idempotent.
- **Rééchelonnement (RG-RES-01)** : réservé aux prêts en retard, motif
  obligatoire, `loan.restructured = true` (visible dans `/reports/portfolio`),
  allongement et/ou nouveau taux, transition `RESCHEDULED → ACTIVE` et une
  ligne d'historique `loan_reschedule` (ancien/nouvel échéancier liés).
- **Idempotence** : le rejeu du remboursement total après clôture doit répondre
  pareil ; c'est pourquoi le contrôle « paiement déjà existant » passe **avant**
  le contrôle du statut du prêt.

### 4. Pièges rencontrés
1. **Deux implémentations L6/L7 fusionnées dans un même dépôt** : deux entités `RiskSnapshot`, deux relais de notifications, des enums en double (`Payment.Status` vs `PaymentStatus`) → l'application ne démarrait plus (`DuplicateMappingException`) puis ne compilait plus. → garder **une seule source par concept**, supprimer le code mort, et laisser Hibernate `validate` arbitrer (il a aussi révélé un `payload` jsonb mappé en `varchar` et un `created_at` jamais rempli). Leçon : après une fusion de branches, `mvnw clean verify` est le seul juge.
2. **Rejeu refusé après clôture** : le contrôle de statut (`ACTIVE/DEFAULTED`) précédait la recherche du paiement idempotent → 409 sur un rejeu légitime. → chercher le paiement d'abord, contrôler l'état ensuite.
3. **Convention 30/360 mal anticipée** : du 19/01 au 03/02 il y a **14** jours 30/360, pas 15 (le mois de janvier compte 30 jours). → ne pas coder en dur une date dans le test d'API : la convention est testée seule (`EarlyRepaymentServiceTest`).
4. **`REDUCE_TERM` vs `REDUCE_INSTALLMENT`** : sur un échéancier à mensualités constantes, « garder la mensualité » redonne mathématiquement le même nombre d'échéances que « garder la durée » ; CA-EAR-02 se démontre donc par la **baisse du nombre d'échéances restantes** et un **solde final à 0**, pas par une comparaison des deux modes.

### 5. Vérifier
```powershell
docker info
.\mvnw.cmd verify   # 110 tests : +7 L8 (devis, total, partiel TERM/INSTALLMENT, rééchelonnement)
```
Scénario : prêt actif 1 M sur 12 mois → devis (indemnité 2 % plafonnée à 66 186) ?
remboursement total 1 020 000 → prêt `CLOSED`, certificat PDF, un seul débit au
rejeu → variante partielle 900 000 en `REDUCE_TERM` → reste recalculé → solde
final = 0.

### 6. État de sortie L8
- [x] Devis de solde exact et documenté (30/360, indemnité plafonnée)
- [x] Remboursement anticipé total idempotent, clôture et certificat
- [x] Remboursement partiel avec recalcul `REDUCE_TERM` / `REDUCE_INSTALLMENT`, historique conservé
- [x] Rééchelonnement motivé et marqué dans les rapports
- [x] `.\mvnw.cmd verify` : **110/110, BUILD SUCCESS**

> Reste : **L9** (COULD : courus quotidiens, provisionnement comptabilisé
> dans FinCore, jours fériés, ArchUnit) et **L10** (MUST : Docker Compose
> bout en bout, CI, README, ADR, glossaire, relecture).

---

## Phase L9 (partielle) — Contre-passation, AML, architecture, calendrier, courus

### 1. Objectif
Compléter la matrice des droits (contre-passation), brancher les règles AML
crédit calculables localement, verrouiller l'architecture par des tests et
ajouter les éléments de pilotage restants (calendrier bancaire, courus).

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Migration V10 | `db/migration/V10__create_reversal_and_aml_tables.sql` | `payment.status REVERSED`, `payment_reversal`, `aml_alert` |
| Migration V11 | `db/migration/V11__create_interest_accrual.sql` | courus d'intérêts, `UNIQUE (prêt, date)` |
| Contre-passation | `repayment/application/PaymentReversalService.java` | posting `LOAN_REVERSAL` compensatoire, annulation d'allocation, protocole 3 temps |
| API paiement | `repayment/api/PaymentController.java` | `POST /payments/{id}/reversal` (CREDIT_MANAGER, motif obligatoire) |
| AML crédit | `compliance/application/AmlMonitoringService.java` | `LOAN-AML-002` (total anticipé < 30 j), `LOAN-AML-003` (3 remboursements par des tiers) |
| API conformité | `compliance/api/ComplianceController.java` | `GET /compliance/alerts`, `PATCH /alerts/{id}` (REVIEWED/DISMISSED) |
| Architecture | `ArchitectureTest` + ArchUnit 1.5.1 | domaine indépendant, entités dans `domain`, pas de `java.util.Date` |
| Calendrier | `shared/domain/BusinessCalendar.java` | week-ends + fêtes fixes et mobiles (Pâques) ; jour métier des crons |
| Courus | `RiskService#accrueInterest` | `encours × taux / 360` par jour, rejouable ; indicateur dans `/reports/portfolio` |
| Tests | `PaymentReversalAndAmlApiTest` (5), `ArchitectureTest` (3), `BusinessCalendarTest` (4) | réversibilité, AML, structure, calendrier |

### 3. À savoir expliquer
- **Contre-passation = écriture inverse, jamais de suppression** : le
  sous-grand-livre est immuable, on ajoute des `REVERSAL` en `DEBIT` (somme =
  montant payé), on remet `payé = max(0, payé − allocation)` et on re-dérive
  l'encours. Le paiement passe `REVERSED` : il sort des rapports d'encaissement
  sans disparaître.
- **Idempotence** : une ligne `payment_reversal` unique par paiement + clé
  FinCore `lc-rev-{paymentId}` ; une contre-passation `PENDING` (panne après
  exécution) est reprise avec la même clé, sans second débit.
- **Refus explicites** : un paiement soldant (prêt `CLOSED`) ou un
  remboursement anticipé total ne sont pas réversibles (il faudrait réouvrir le
  prêt) — `409` plutôt qu'une écriture fausse.
- **AML** : alertes locales dédupliquées par `(règle, prêt)` ; l'AUDITOR les
  lit mais ne les traite pas (lecture seule, matrice §6). `LOAN-AML-001`
  (retrait externe après décaissement) dépend des mouvements FinCore : non
  calculable dans LoanCore, documenté.
- **ArchUnit** : les règles s'exécutent en test et échouent si un import
  interdit apparaît (Spring ou infrastructure dans le domaine). Elles
  documentent ADR-001 de façon exécutable.
- **Calendrier bancaire** : le jour métier d'un batch est le dernier jour
  ouvré ; l'idempotence `job_run` évite le doublon. Les échéances du contrat
  ne sont jamais décalées.
- **Courus** : `encours × taux annuel / 360` par jour métier, une ligne par
  prêt et par date ; l'indicateur des rapports est `Σ courus − Σ intérêts
  encaissés` (jamais négatif).

### 4. Pièges rencontrés
1. **Rejeu d'une clé déjà contre-passée** : sans un statut explicite
   `REVERSED`, `prepare` retombait dans la branche « PENDING » et re-postait.
   → ajouter `REVERSED` à l'enum et le refuser dans la préparation.
2. **Contre-passation d'un plan total** : le JSON stocké n'est pas un
   `AllocationPlan` mais un `FullEarlyPlan` → distinguer les deux formats sur
   des champs discriminants (`principal` + `indemnity`) avant désérialisation.
3. **ArchUnit analysait aussi les tests** (127 violations sans rapport) :
   → `ImportOption.DoNotIncludeTests`. Et une liste blanche d'imports aurait
   interdit Jackson au domaine du scoring (la grille est du JSON) : préférer une
   règle « interdiction de Spring / infrastructure / api ».

### 5. Vérifier
```powershell
docker info
.\mvnw.cmd verify   # 122 tests : +5 contre-passation/AML, +3 ArchUnit, +4 calendrier
```

### 6. État de sortie L9 (partielle)
- [x] Contre-passation testée (droits, motif, restauration exacte, refus)
- [x] Alertes AML-002 / AML-003 avec consultation et traitement
- [x] Règles d'architecture exécutables (ArchUnit)
- [x] Calendrier bancaire (week-ends + fêtes) et courus d'intérêts quotidiens
- [x] `.\mvnw.cmd verify` : **122/122, BUILD SUCCESS**

> Non fait (COULD) : provisionnement **comptabilisé** dans FinCore (RG-RPT-07 :
> les comptes système de provisions n'existent pas dans l'API interne FinCore)
> et `LOAN-AML-001` (mouvements du grand livre FinCore hors LoanCore).

---

## Phase L10 — Livraison (Docker, CI, documentation)

### 1. Objectif
Rendre le projet livrable depuis un clone propre : `docker compose up --build`
fonctionnel, intégration continue, documentation de reprise en main et
décisions d'architecture traçables.

### 2. Livré
| Élément | Fichier | Rôle |
|---|---|---|
| Image | `Dockerfile` | multi-étapes Maven+JDK 25 → JRE 25, utilisateur non-root, healthcheck actuator |
| Orchestration | `docker-compose.yml` | FinCore + LoanCore + leurs deux bases, réseau commun, volumes |
| Environnement | `.env.example` | modèle documenté (secrets partagés, ports, URLs) |
| CI | `.github/workflows/ci.yml` | `mvnw verify` (Testcontainers) + validation compose + build de l'image |
| Guide d'entrée | `README.md` | stack, architecture, démarrage, API, scénario de démo, état des phases |
| ADR | `docs/adr/ADR-001 … 006` + index | architecture modulaire, 3 temps FinCore, idempotence/outbox, sous-grand-livre immuable, batchs idempotents, concurrence |
| Glossaire | `docs/GLOSSAIRE.md` | termes métier crédit et techniques |

### 3. À savoir expliquer
- **Deux bases, deux services, un réseau** : chaque service possède ses données
  (un schéma, un propriétaire) ; la communication passe par l'API interne FinCore
  avec un jeton `SERVICE`.
- **Un seul secret JWT** partagé : LoanCore ne fait que valider les jetons émis
  par FinCore (resource server), il n'en émet jamais.
- **`server.port: 8081`** : FinCore occupe 8080 ; le compose mappe 8081.
- **CI réaliste** : les runners GitHub ont Docker, donc Testcontainers y teste
  un vrai PostgreSQL 17, exactement comme en local.

### 4. Pièges rencontrés
1. **`docker compose config` échoue sans `.env`** : la variable
   `FINCORE_JWT_SECRET` est déclarée obligatoire (`:?`). → fournir une valeur
   bidon dans la CI pour la seule validation du fichier.
2. **Dockerfile en mode hors ligne avant d'avoir les dépendances** :
   `dependency:go-offline -o` dans une image vierge échoue. → télécharger en
   ligne, puis `package -o`.
3. **`curl` absent de l'image JRE** : le healthcheck serait toujours en échec.
   → installation de `curl` dans la couche d'exécution.
4. **`mvnw` dans l'image Docker** : `distributionType=only-script` exige
   `curl`/`wget`/`unzip` pour télécharger Maven, absents de `eclipse-temurin:25-jdk`.
   En local une couche Docker en cache masquait l'échec ; en CI (toujours froid)
   le job « Image Docker & compose » échouait en ~30 s. → stage de build basé sur
   l'image officielle `maven:3.9-eclipse-temurin-25` (`mvn` préinstallé), vérifié
   par `docker build --no-cache`.

### 5. Vérifier
```powershell
docker compose config --quiet        # avec FINCORE_JWT_SECRET défini
.\mvnw.cmd verify                   # 122 tests + seuil de couverture
docker build -t loancore:local .     # image de ce projet
docker compose up --build           # FinCore :8080, LoanCore :8081
```
Test de fumée réellement exécuté : image LoanCore démarrée contre le
PostgreSQL du compose → `GET /actuator/health` = `UP`, migrations V1→V10
appliquées, `Server started on 8081`. Le `compose up --build` complet dépend
aussi de l'image FinCore (autre dépôt) dont le Dockerfile doit être mis au même
niveau (`dependency:go-offline` en ligne, `curl` installé).

### 6. État de sortie L10
- [x] Image Docker non-root, healthcheck actuator, compose complet
- [x] CI (tests + compose + build image)
- [x] README, ADR, glossaire, guide, formules, scoring, questions d'entretien
- [x] Couverture JaCoCo : **85 % global**, **86 % sur domain+application**
      (seuil 80 % vérifié automatiquement au `verify`)
- [x] `.\mvnw.cmd verify` : **122/122, BUILD SUCCESS**
