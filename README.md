# LoanCore

Moteur de crédit de la plateforme bancaire **FinCore** : simulation, scoring
explicable, octroi, décaissement orchestré, remboursements, recouvrement et
pilotage du risque. LoanCore **ne détient jamais l'argent** : le grand livre
appartient à FinCore, LoanCore lui envoie des *postings* idempotents.

> Projet de portfolio UEMOA (XOF), Java 25 · Spring Boot 4 · PostgreSQL 17 ·
> Docker. Spécification complète : `CAHIER_DES_CHARGES - LoanCore.md`.

## Stack

| Couche | Choix |
|---|---|
| Langage | Java 25 (LTS) |
| Framework | Spring Boot 4.1 (Web MVC, Data JPA, Security OAuth2 Resource Server) |
| Base | PostgreSQL 17 + Flyway (V1 → V10) |
| Sécurité | JWT HS256 **émis par FinCore**, validé ici (`@PreAuthorize`, matrice des rôles) |
| Erreurs | RFC 9457 `application/problem+json` |
| PDF | OpenPDF (contrat, certificat de solde) |
| Tests | JUnit 5, Testcontainers (PostgreSQL réel), MockMvc, AssertJ, WireMock, Mockito |

## Architecture

Organisation **par domaine métier** (package-by-feature), chaque module en
`domain` / `application` / `infrastructure` / `api` :

```
com.wince.loancore
├── application/    demandes, documents, workflow (4 yeux, seuils)
├── scoring/        grille versionnée, moteur explicable, knock-outs
├── loan/           prêt, échéancier, sous-grand-livre, rééchelonnement
├── contract/       contrat et certificat de solde (PDF + SHA-256)
├── disbursement/   décaissement orchestré et reprise
├── repayment/      allocation, remboursement anticipé, contre-passation
├── collection/     tâches de recouvrement, promesses de paiement
├── reporting/      DPD, classification, pénalités, PAR30/90, provisions
├── notification/   outbox transactionnelle + passerelle simulée
├── compliance/     audit immuable, alertes AML crédit
├── batch/          idempotence des traitements (job_run)
├── integration/    port FinCore + adaptateur HTTP (retry, circuit breaker)
├── product/        catalogue de produits versionnés
├── simulation/     moteur d'amortissement exact (annuité, constante, in fine)
├── admin/          paramètres système
└── shared/         Money, Rate, Clock, erreurs, corrélation, sécurité
```

Règles structurantes :

- **Aucun appel HTTP dans une transaction JPA** : séquence
  *intention committée → appel FinCore → résultat committé* (ADR-002).
- **Idempotence de bout en bout** : clés déterministes, outbox, `job_run`,
  index uniques partiels (ADR-003, ADR-005).
- **Sous-grand-livre immuable** (trigger) : l'encours est *dérivé*, jamais
  décrémenté à la main (ADR-004).

## Démarrage

### Avec Docker Compose (tout-en-un)

```powershell
Copy-Item .env.example .env     # puis éditer les secrets
docker compose up --build
```

- FinCore : http://localhost:8080
- LoanCore : http://localhost:8081
- Bases : FinCore 5433, LoanCore 5434

### En local (base + application)

```powershell
docker compose up -d fincore-db loancore-db
.\mvnw.cmd spring-boot:run
```

Swagger (profil dev) : http://localhost:8081/swagger-ui.html

## Tests

```powershell
docker info          # Testcontainers exige le daemon Docker
.\mvnw.cmd verify    # 122 tests + seuil de couverture
```

Couverture (JaCoCo) : **85 %** des lignes au global, **86 %** sur
`domain` + `application` — le seuil de 80 % du cahier est vérifié par le build
(rapport HTML dans `target/site/jacoco/index.html`).

Architecture vérifiée par ArchUnit (`ArchitectureTest`), calendrier bancaire
(Bénin, jours fériés) et courus d'intérêts quotidiens couverts en L9.

Les tests démarrent un **vrai** PostgreSQL (Testcontainers) et un faux FinCore
pilotable (succès, 409 métier, timeout après exécution, panne) : ils vérifient
le comportement SQL réel (`FOR UPDATE`, `jsonb`, triggers) et l'injection de
pannes.

## API (extrait)

| Méthode | Chemin | Rôle |
|---|---|---|
| POST | `/api/v1/simulations` | CUSTOMER, staff |
| POST | `/api/v1/applications` · `/{id}/submit` | CUSTOMER |
| POST | `/api/v1/applications/{id}/decision` | LOAN_OFFICER, CREDIT_MANAGER |
| GET | `/api/v1/loans` · `/{id}` · `/{id}/schedule` · `/{id}/contract.pdf` | CUSTOMER (siens), staff |
| POST | `/api/v1/loans/{id}/sign` | CUSTOMER |
| POST | `/api/v1/loans/{id}/disbursement/retry` | CREDIT_MANAGER |
| POST | `/api/v1/loans/{id}/repayments` | CUSTOMER (`Idempotency-Key`) |
| GET | `/api/v1/loans/{id}/payoff-quote` | CUSTOMER |
| POST | `/api/v1/loans/{id}/early-repayment` | CUSTOMER |
| POST | `/api/v1/loans/{id}/reschedule` · `/{id}/write-off` | CREDIT_MANAGER |
| POST | `/api/v1/payments/{id}/reversal` | CREDIT_MANAGER |
| GET/PATCH | `/api/v1/collections/tasks` · `/{id}` | CREDIT_MANAGER, COLLECTOR |
| GET | `/api/v1/reports/{portfolio,aging,provisioning,cashflow-forecast}` | CREDIT_MANAGER, ADMIN, AUDITOR |
| GET | `/api/v1/compliance/alerts` | CREDIT_MANAGER, ADMIN, AUDITOR |
| POST | `/api/v1/admin/jobs/{name}/run?date=` | ADMIN |

Un `CUSTOMER` ne voit jamais les données d'un autre client : **404, jamais 403**.

## Scénario de démonstration

1. inscription / KYC / compte / dépôt côté FinCore ;
2. simulation → demande → scoring automatique → contrat PDF → signature →
   décaissement ;
3. prélèvements et remboursements, retards, pénalités, rapports PAR30/90 ;
4. remboursement anticipé, rééchelonnement, contre-passation, passage en perte.

## Documentation

| Fichier | Contenu |
|---|---|
| `docs/GUIDE_DETAILLE.md` | Guide phase par phase : objectifs, livrables, pièges réels, vérification |
| `docs/FORMULES.md` | Formules financières et exemples chiffrés à la main |
| `docs/SCORING.md` | Grille, knock-outs, mode dégradé, explicabilité |
| `docs/QUESTIONS_ENTRETIEN.md` | Questions d'entretien (avec réponses) |
| `docs/GLOSSAIRE.md` | Glossaire métier et technique |
| `docs/adr/` | Décisions d'architecture (ADR) |

## État des phases

| Phase | Contenu | État |
|---|---|---|
| L0-L5 | Socle, produits, simulation, workflow, scoring, contrat/décaissement | ✅ |
| L6 | Remboursements, allocation, prélèvements, retards, pénalités, rapports | ✅ |
| L7 | Recouvrement : relances, tâches, promesses, passage en perte | ✅ |
| L8 | Remboursement anticipé, rééchelonnement | ✅ |
| L9 (COULD) | Contre-passation, alertes AML | ✅ partiel |
| L10 (MUST) | Docker, CI, README, ADR, glossaire | ✅ |

Reste documenté : courus quotidiens, provisionnement comptabilisé dans FinCore,
jours fériés, `LOAN-AML-001`, ArchUnit.
