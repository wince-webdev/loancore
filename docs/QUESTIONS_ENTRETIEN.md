# Préparation aux entretiens — Java / Spring Boot / Banque

> Questions posées en entretien (junior → intermédiaire) et réponses
> **modèles**, illustrées par ce qu'on a réellement construit dans FinCore
> et LoanCore. Objectif : savoir expliquer ses choix, pas réciter.
>
> Astuce : pour chaque réponse, savoir donner **un exemple concret du
> projet** — c'est ce qui différencie un candidat qui a « lu » d'un
> candidat qui a « fait ».

---

## 1. Java — langage et fondamentaux

### Q1. Différence entre `==` et `.equals()` ?
`==` compare les références (ou les valeurs pour les primitifs), `.equals()`
compare le contenu selon l'implémentation. Pour les objets métier
(`UUID`, `BigDecimal`, `String`), on utilise `.equals()`. Pour les montants,
on utilise `compareTo()` de `BigDecimal` car `1.0` et `1.00` ne sont pas
`equals()` mais sont égaux numériquement — piège classique en finance.

### Q2. Pourquoi `BigDecimal` et pas `double` pour l'argent ?
`double` est un flottant binaire : `0.1 + 0.2 != 0.3`. En comptabilité, une
erreur d'arrondi casse l'équilibre du grand livre. `BigDecimal` est décimal,
avec une échelle explicite (`NUMERIC(19,4)` en base). On fixe l'échelle par
devise : XOF = 0 décimale, EUR/USD = 2.

### Q3. Que fait `BigDecimal.stripTrailingZeros()` ? Un piège ?
Il enlève les zéros non significatifs (`100.0000` → `1E+2`). Attention :
`toPlainString()` est nécessaire pour éviter la notation scientifique. On
l'utilise dans le calcul du hash d'écriture pour que la valeur sémantique
soit stable entre Java et PostgreSQL.

### Q4. `record` vs classe classique ?
Un `record` est immuable, génère constructeur, `equals`, `hashCode`,
`toString`, et expose des accesseurs sans préfixe `get`. Parfait pour les
DTO (`InternalPostingRequest`, `LedgerMovement`). Une entité JPA ne peut pas
être un `record` (Hibernate a besoin d'un constructeur vide et de champs
mutables).

### Q5. `Optional` : quand l'utiliser, quand l'éviter ?
Pour les retours de recherche (`findById`). On évite `Optional` en champ,
en paramètre et dans les collections. On ne fait pas `optional.get()` sans
`isPresent()` : on utilise `orElseThrow`, `map`, `orElse`.

### Q6. Checked vs unchecked exceptions ?
Checked = doit être déclarée/gérée (`IOException`). Unchecked =
`RuntimeException`, pas obligatoire de la déclarer. Spring transactionnel
ne rollback que sur unchecked par défaut. Notre `FinCoreException` est une
`RuntimeException` : une règle métier violée annule la transaction.

### Q7. `Stream` : `map` vs `flatMap` ?
`map` transforme 1→1. `flatMap` transforme 1→N puis aplatit. Exemple :
`entries.stream().map(LedgerMovement::accountId).distinct().toList()`.

### Q8. Pourquoi `List.of()` / `toList()` sont-ils immuables ?
`List.of()` et `Stream.toList()` renvoient des listes non modifiables.
Utile pour les constantes et la sécurité ; si on doit modifier, on utilise
`new ArrayList<>(...)`. On l'a fait dans `InternalPostingService` pour
construire les mouvements.

### Q9. `switch` expression (Java 14+) ?
`switch` peut renvoyer une valeur avec `->` et `yield`, sans `break`
(évite le fall-through). On l'utilise pour mapper le type de posting vers
l'enum, avec un `default` qui lève une erreur métier.

### Q10. Que change Java 21/25 pour un projet Spring Boot ?
Virtual threads (threads légers, utiles pour les I/O bloquantes),
pattern matching, `record patterns`, scoped values. Pour la banque, les
virtual threads simplifient la concurrence mais ne remplacent pas les
verrous SQL : la cohérence reste en base.

---

## 2. Spring Boot — cœur

### Q11. À quoi sert l'injection de dépendances ?
À découpler : une classe déclare ce dont elle a besoin via son constructeur,
le conteneur fournit les implémentations. Avantages : testabilité,
lisibilité, pas de `new` disséminé. On privilégie l'injection par
constructeur (champs `final`, pas de `@Autowired` nécessaire s'il n'y a
qu'un constructeur).

### Q12. `@Component`, `@Service`, `@Repository`, `@Controller` ?
Ce sont des stéréotypes `@Component` spécialisés : `@Service` = logique
métier, `@Repository` = accès données (+ traduction des exceptions),
`@Controller`/`@RestController` = web. Fonctionnellement proches, ils
documentent l'intention et activent des comportements ciblés.

### Q13. `@Transactional` : que se passe-t-il exactement ?
Spring crée un proxy autour du bean. À l'entrée, il ouvre (ou rejoint) une
transaction ; à la sortie normale, il commit ; sur `RuntimeException`, il
rollback. Pièges : appel interne à la même classe (le proxy est contourné),
méthode `private` (non proxifiable), exception checked (pas de rollback par
défaut).

### Q14. Propagation `REQUIRED` vs `REQUIRES_NEW` ?
`REQUIRED` (défaut) : rejoint la transaction existante ou en crée une.
`REQUIRES_NEW` : suspend la transaction courante et en ouvre une nouvelle
(utile pour un audit qui doit survivre à un rollback métier). Dans notre
cas, l'audit est journalisé après le commit du posting.

### Q15. Isolation `READ_COMMITTED` vs `SERIALIZABLE` ?
`READ_COMMITTED` (défaut PostgreSQL) : on ne lit que des données
committées, mais une même requête peut voir des valeurs différentes.
`SERIALIZABLE` : équivalent à une exécution séquentielle, plus sûr mais plus
de conflits/retries. Pour les soldes, on préfère `READ_COMMITTED` +
**verrou pessimiste** ciblé plutôt que `SERIALIZABLE` global.

### Q16. Comment gérer les erreurs proprement en API REST ?
Un `@RestControllerAdvice` (`GlobalExceptionHandler`) traduit les exceptions
en `application/problem+json` (RFC 9457) : `type`, `title`, `status`,
`detail`, `instance`, plus `code` métier et `traceId`. On ne renvoie jamais
de stack trace au client.

### Q17. `application.yml` vs `application.properties` ?
Même chose, YAML est hiérarchique et plus lisible. On utilise des profils
(`dev`, `test`, `prod`) et des variables d'environnement pour les secrets.
Le fichier `.env` local n'est jamais commité.

### Q18. Pourquoi `spring.jpa.hibernate.ddl-auto=validate` ?
Pour que **Flyway** soit le seul propriétaire du schéma. Hibernate vérifie
que les entités correspondent aux tables, mais ne crée/modifie rien. Cela
évite les dérives entre environnements.

### Q19. Flyway : pourquoi des migrations versionnées ?
Chaque changement de schéma est un fichier `V<n>__description.sql`,
appliqué une seule fois et historisé dans `flyway_schema_history`. Une
migration déjà appliquée ne se modifie **jamais** : on en crée une nouvelle
(`V12`, `V13`…). C'est reproductible en CI, en prod et chez chaque dev.

### Q20. `@ConfigurationProperties` vs `@Value` ?
`@ConfigurationProperties` regroupe et type-fort une arborescence de
configuration, avec validation possible. `@Value` est ponctuel et fragile
(pas de typage complexe). Pour un bloc `fincore.security`, on préfère
`@ConfigurationProperties`.

---

## 3. Spring Security et JWT

### Q21. Comment fonctionne l'authentification JWT ici ?
FinCore émet un JWT HS256 signé avec un secret partagé (`FINCORE_JWT_SECRET`).
Le client l'envoie dans `Authorization: Bearer …`. Spring Security le valide
via un `JwtDecoder` (signature + expiration) puis un converter lit le claim
`role` et construit les autorités `ROLE_*`.

### Q22. Différence authentification / autorisation ?
Authentification = « qui es-tu ? » (valider le jeton). Autorisation =
« as-tu le droit ? » (`@PreAuthorize("hasRole('SERVICE')")`). On renvoie
`401` si non authentifié, `403` si authentifié mais sans droit — c'est
exactement CA-L0-02.

### Q23. Pourquoi `SessionCreationPolicy.STATELESS` ?
Une API JWT ne stocke pas de session serveur : chaque requête porte son
jeton. Cela simplifie le scale horizontal (pas de sticky session) et évite
le CSRF (pas de cookie de session). On désactive donc CSRF, qui protège les
formulaires HTML, pas les appels Bearer.

### Q24. HS256 vs RS256 ?
HS256 = secret partagé symétrique (simple, mais tous les services doivent
connaître le secret). RS256 = paire clé privée/publique (l'émetteur signe,
les autres vérifient avec la clé publique). Pour un petit écosystème
FinCore/LoanCore, HS256 est acceptable ; à grande échelle, RS256/JWKS est
préférable.

### Q25. Où stocker le secret JWT ?
Jamais dans le code ni dans Git. En local : `.env` non versionné. En prod :
variables d'environnement ou coffre-fort de secrets (Vault, AWS Secrets
Manager). Le code échoue au démarrage si le secret manque (fail fast).

### Q26. Comment empêcher un client de lire les données d'un autre ?
Double contrôle : `@PreAuthorize` pour le rôle, **et** contrôle
d'appartenance dans la requête/service (`customerId` du jeton comparé à
celui de la ressource). On renvoie `404` (pas `403`) pour ne pas révéler
l'existence de la ressource — CA-ACC-02.

### Q27. Pourquoi un rôle `SERVICE` plutôt qu'un compte admin ?
Le principe du moindre privilège : LoanCore n'a besoin que des routes
internes. Un rôle dédié limite la surface d'attaque, permet des audits
spécifiques et évite qu'une compromission de LoanCore donne les droits admin
FinCore.

---

## 4. JPA / Hibernate

### Q28. `@Entity` vs `@Table` ?
`@Entity` déclare une classe persistante ; `@Table` précise le nom de table
(et les contraintes). Sans `@Table`, Hibernate déduit le nom de la classe.

### Q29. `@Enumerated(EnumType.STRING)` vs `ORDINAL` ?
`STRING` stocke le nom (`ACTIVE`), lisible et robuste au réordonnancement.
`ORDINAL` stocke l'index (0,1,2) : fragile si on insère une valeur au
milieu. On utilise toujours `STRING` pour les enums métier.

### Q30. `FetchType.LAZY` vs `EAGER` ?
`LAZY` charge la relation à la première utilisation ; `EAGER` la charge
immédiatement. Par défaut on met `LAZY` et on charge explicitement ce dont
on a besoin, pour éviter le `N+1` et les surprises hors transaction
(`LazyInitializationException`). On désactive `open-in-view`.

### Q31. Qu'est-ce que le problème `N+1` ?
Une requête charge N entités, puis N requêtes supplémentaires pour une
relation. Solution : `JOIN FETCH`, `@EntityGraph`, ou une projection/DTO
avec une requête dédiée. On le surveille via les logs SQL.

### Q32. `@Version` (verrou optimiste) vs verrou pessimiste ?
Optimiste : on vérifie la version au commit ; en cas de conflit,
`OptimisticLockException` (à retry). Pessimiste : `SELECT … FOR UPDATE`
bloque la ligne jusqu'au commit. Pour un solde bancaire, le pessimiste est
plus simple et déterministe ; l'optimiste convient aux lectures concurrentes
peu conflictuelles.

### Q33. Comment éviter un deadlock avec plusieurs verrous ?
On acquiert les verrous dans un **ordre global** (ici UUID croissant). Deux
transactions qui verrouillent A puis B ne peuvent pas se bloquer
mutuellement si tout le monde suit le même ordre. C'est ce que fait
`LedgerService.lockAccounts`.

### Q34. `save` vs `saveAndFlush` ?
`save` planifie l'`INSERT/UPDATE` ; `saveAndFlush` force l'exécution SQL
immédiate (utile pour déclencher une contrainte unique tout de suite, comme
dans l'idempotence). `flush` n'est pas `commit` : la transaction peut encore
être annulée.

### Q35. `@Query` JPQL vs `nativeQuery` ?
JPQL raisonne en entités/champs (portable). `nativeQuery` écrit du SQL
PostgreSQL (puissant pour `FOR UPDATE`, `jsonb`, `ILIKE`, mais moins
portable). On utilise native quand JPQL ne suffit pas, avec des paramètres
nommés pour éviter l'injection SQL.

---

## 5. PostgreSQL, transactions et cohérence

### Q36. Qu'est-ce que l'ACID ?
Atomicité (tout ou rien), Cohérence (contraintes respectées), Isolation
(transactions concurrentes ne se voient pas à moitié), Durabilité (commit
survivant à un crash). Le grand livre repose sur A + I : une transaction et
ses écritures sont indivisibles.

### Q37. Comment garantir qu'un débit et un crédit sont atomiques ?
Tout se fait dans **une seule transaction SQL** : insertion de la
transaction métier, des écritures, mise à jour des soldes. Si une étape
échoue, rollback complet (RG-LED-01). On ne fait jamais deux commits
séparés pour un même mouvement d'argent.

### Q38. Pourquoi un index unique partiel sur `external_reference` ?
PostgreSQL permet `CREATE UNIQUE INDEX … WHERE external_reference IS NOT
NULL`. Ainsi les anciennes transactions sans référence ne se gênent pas,
mais deux postings LoanCore avec la même référence sont impossibles. C'est
une garantie **au niveau base**, pas seulement applicative.

### Q39. `CHECK` constraint : à quoi ça sert si on valide en Java ?
La validation Java donne un message clair ; la contrainte SQL est le
**dernier rempart** (import direct, bug, autre service). On double : `400`
côté API, `CHECK` côté base. Exemple : `role IN (...)`.

### Q40. Comment fonctionne `SELECT … FOR UPDATE` ?
Il pose un verrou exclusif sur les lignes lues jusqu'au commit. Une autre
transaction qui veut les verrouiller attend. C'est la base du contrôle de
solde fiable : on lit le solde **après** avoir verrouillé, donc personne ne
peut le modifier entre la vérification et l'écriture.

### Q41. `jsonb` vs `json` en PostgreSQL ?
`jsonb` stocke un format binaire indexable (opérateurs, index GIN),
`json` stocke le texte brut. On utilise `jsonb` pour les corps de réponse
idempotents et les détails d'audit, car on peut les interroger.

### Q42. Pourquoi `NUMERIC(19,4)` pour les montants ?
Assez large pour les montants bancaires, avec 4 décimales pour les devises
à cents et les taux. On évite `FLOAT`/`DOUBLE`. L'échelle métier est
appliquée en plus par devise.

---

## 6. Architecture et conception

### Q43. Architecture en couches : quelles couches ?
`api` (contrôleurs + DTO), `application` (services, cas d'usage),
`domain` (entités, enums, règles), `repository` (accès données),
`infrastructure` (sécurité, config, filtres). Le sens des dépendances va
vers le domaine ; l'infrastructure dépend du domaine, pas l'inverse.

### Q44. Pourquoi séparer DTO et entité ?
Pour ne pas exposer le modèle de persistance (fuites de champs, couplage,
sérialisation imprévisible) et pour contrôler ce que l'API renvoie
(ex. `InternalCustomerResponse` masque le numéro de pièce). Les DTO
portent aussi la validation `jakarta.validation`.

### Q45. Monolithe vs microservices : pourquoi deux services ?
Séparation des responsabilités : FinCore = banque/ledger, LoanCore =
crédit/scoring. Mais on reste pragmatique : deux services, un appel
synchrone HTTP interne, pas de bus d'événements pour l'instant. On pourra
introduire des événements (outbox) quand le couplage temporel posera
problème.

### Q46. Qu'est-ce que l'idempotence et pourquoi est-ce critique ?
Une opération idempotente peut être rejouée sans changer le résultat. En
paiement, un timeout réseau ne dit pas si l'opération a réussi : le client
rejoue avec la même clé et doit obtenir **la même réponse**, sans double
débit. On stocke clé → hash de requête → statut → corps de réponse.

### Q47. Comment gérer un conflit d'idempotence ?
Trois cas : même clé + même corps → rejeu de la réponse ; même clé + corps
différent → `422 IDEMPOTENCY_KEY_REUSED` ; requête encore en cours → `409
REQUEST_IN_PROGRESS`. La clé est unique par utilisateur.

### Q48. Qu'est-ce qu'un grand livre en partie double ?
Chaque mouvement crée au moins deux écritures : un débit et un crédit de
même montant. Σ débits = Σ crédits. Le solde d'un compte = Σ crédits −
Σ débits. On ne modifie jamais une écriture (immuabilité) ; on la
contre-passe par une écriture inverse.

### Q49. Pourquoi chaîner les écritures par hash ?
Chaque écriture contient `prev_hash` et `entry_hash = SHA-256(prev_hash +
transaction_id + account_id + direction + amount + currency + created_at)`.
Modifier une écriture casse la chaîne, ce qui rend toute altération
détectable (auditabilité). C'est une forme de journal infalsifiable.

### Q50. Que signifie « le solde est dénormalisé » ?
On stocke `account.balance` en plus des écritures, pour lire vite. La
source de vérité reste le grand livre ; une vérification (`ledger/verify`)
recalcule Σ crédits − Σ débits et compare. Si ça diverge, alerte critique.

### Q51. Comment calculer un solde moyen journalier ?
On part du solde avant la fenêtre, puis on rejoue les écritures jour par
jour en reportant le solde de fin de journée, et on moyenne. Un jour sans
mouvement garde le solde de la veille.

### Q52. Comment mesurer la régularité de revenus ?
On calcule les crédits par mois, puis l'écart-type relatif (coefficient de
variation = écart-type / moyenne). `0` = parfaitement régulier ; une valeur
élevée = revenus irréguliers. C'est un facteur de scoring simple et
explicable.

---

## 7. Tests

### Q53. Pyramide des tests ?
Beaucoup de tests unitaires (rapides, sans I/O), moins de tests
d'intégration (base réelle), très peu de tests end-to-end. Ici, les règles
du grand livre dépendent de SQL (verrous, contraintes) : on teste en
intégration avec **Testcontainers PostgreSQL**, pas avec une base mockée.

### Q54. Pourquoi Testcontainers plutôt que H2 ?
H2 n'a pas le même comportement SQL (types, `FOR UPDATE`, `jsonb`,
triggers, index partiels). Tester sur H2 donnerait une fausse confiance.
Testcontainers démarre un vrai PostgreSQL jetable, identique à la prod.

### Q55. `MockMvc` : que teste-t-il ?
Le chemin HTTP complet (filtres de sécurité, validation, contrôleur,
sérialisation, gestion d'erreurs) sans démarrer un vrai serveur réseau.
Parfait pour vérifier les codes HTTP, les corps problem+json et les rôles.

### Q56. Comment rendre un test de concurrence fiable ?
On ne teste pas le non-déterminisme : on vérifie un **invariant** après N
opérations concurrentes (ex. Σ des soldes d'une devise = 0). On utilise des
barrières (`CountDownLatch`) pour lancer les threads ensemble et un
`ExecutorService` pour les attendre.

### Q57. Que teste CA-L0-01 exactement ?
Deux choses : (1) un posting déséquilibré renvoie 400 **et** ne laisse
aucune écriture ni modification de solde ; (2) un rejeu avec la même clé
renvoie la même réponse et ne crée pas de seconde écriture. C'est le
critère qui prouve l'atomicité et l'idempotence.

---

## 8. Docker et exploitation

### Q58. Conteneur vs machine virtuelle ?
Un conteneur partage le noyau de l'hôte (isolation par namespaces/cgroups),
démarre en secondes et est léger. Une VM embarque un OS complet, démarre en
minutes et est plus lourde. Pour PostgreSQL de test, le conteneur est idéal.

### Q59. `docker compose` : à quoi ça sert ?
À décrire plusieurs services (API, PostgreSQL, réseau, volumes) dans un
fichier YAML et à les démarrer ensemble avec des dépendances (`depends_on`,
healthchecks). On l'utilise pour l'environnement de dev et les tests.

### Q60. `HEALTHCHECK` et `depends_on: condition: service_healthy` ?
Le healthcheck teste que le service répond vraiment (ex. `pg_isready`).
`depends_on` avec condition attend que le service soit **sain**, pas juste
démarré. Cela évite que l'API démarre avant que PostgreSQL accepte les
connexions.

### Q61. Pourquoi un utilisateur non-root dans le conteneur ?
Moindre privilège : si l'application est compromise, l'attaquant n'a pas
root dans le conteneur. On utilise une image JRE slim et un utilisateur
dédié.

### Q62. Que faire si Docker Desktop ne démarre pas ?
Diagnostic : `docker version` (client OK ?), `docker info` (démon ?),
services Windows/WSL. Les tests Testcontainers échouent avec « Could not
find a valid Docker environment ». Ce n'est pas un bug du code : il faut
réparer/relancer Docker avant de rejouer `mvn test`.

---

## 9. Questions « projet » à préparer

### Q63. « Parle-moi de ton projet. »
FinCore est une API bancaire (comptes, dépôts, retraits, virements, grand
livre en partie double, audit). LoanCore est le moteur de crédit qui
s'appuie dessus via une API interne. J'ai conçu le schéma, les règles de
gestion, la sécurité JWT, l'idempotence des paiements, le chaînage de
hash, et les tests d'intégration Testcontainers.

### Q64. « Quel a été le plus gros défi technique ? »
La cohérence des soldes sous concurrence : verrouillage pessimiste ordonné,
transaction unique, contrôle de solde sous verrou, idempotence des rejeux.
Et l'auditabilité : écritures immuables + chaînage de hash + audit log.

### Q65. « Un choix que tu regretterais / referais autrement ? »
Exemple honnête : au début, la validation d'équilibre était uniquement
dans le grand livre (500). On l'a remontée dans le service interne pour
renvoyer 400, plus correct côté API. Autre piste d'amélioration : passer
l'audit dans la même transaction que le posting, ou utiliser un outbox
pattern pour les événements.

### Q66. « Comment ajouterais-tu des tests de charge ? »
k6 ou Gatling sur les endpoints de posting, avec un jeu de clés
d'idempotence uniques ; mesurer latence p95, débit, taux d'erreur, et
vérifier l'invariant Σ soldes = 0 après la charge. Surveiller les
verrous/blocages PostgreSQL (`pg_stat_activity`, `pg_locks`).

### Q67. « Comment sécuriserais-tu davantage l'API interne ? »
Réseau privé (pas exposée publiquement), mTLS entre services, rotation du
secret JWT, restriction IP, rate limiting, journalisation centralisée,
alertes sur les refus 403/422 anormaux.

### Q68. « Que se passe-t-il si LoanCore rejoue un posting après un timeout ? »
Il renvoie la même `Idempotency-Key`. FinCore retrouve l'enregistrement
`COMPLETED` et renvoie le corps initial sans réécrire au grand livre. Si la
clé est réutilisée avec un corps différent, `422`. Si la première requête
est encore en cours, `409`.

### Q69. « Comment garantis-tu qu'un découvert n'est pas créé ? »
Le compte client débité est verrouillé (`FOR UPDATE`), son solde est relu
sous verrou, comparé au débit cumulé ; si insuffisant, `422` avant toute
écriture. Les comptes système (portefeuille, produits) ne sont pas soumis à
ce contrôle.

### Q70. « Pourquoi ne pas faire confiance aux données envoyées par le client
pour le scoring ? »
Parce qu'elles sont déclaratives et falsifiables. On recalcule les
indicateurs depuis le grand livre (mouvements réels) et l'audit (refus
réels). C'est plus coûteux mais beaucoup plus fiable et défendable.

---

## 10. Résilience, décaissement et contrat (phase L5)

### Q71. « Explique le protocole en 3 temps du décaissement. »
(1) Transaction locale : `SIGNED → DISBURSING` + événement enregistré, **commit**.
(2) **Hors transaction** : appel `POST /internal/postings` avec la clé
idempotente `loan-{id}-disbursement`.
(3) Transaction locale : `DISBURSING → ACTIVE`, génération de l'échéancier,
écriture `DISBURSEMENT` au sous-grand-livre avec `fincore_posting_id`.
L'étape 2 ne doit jamais être à l'intérieur d'une transaction JPA ouverte.

### Q72. « Pourquoi ne jamais appeler FinCore dans une transaction JPA ? »
Une transaction reste ouverte pendant tout l'appel HTTP (2 s à 5 s) : verrous
conservés, connexions du pool occupées, et si l'appel réussit mais que le
commit échoue, FinCore et LoanCore divergent sans rattrapage. La séquence
« intention committée → appel externe → résultat committé » (RG-INT-04)
réduit la fenêtre incohérente à un état **intermédiaire rattrapable**
(`DISBURSING`), jamais à une perte ou un double.

### Q73. « FinCore a exécuté le décaissement mais le timeout est survenu :
que se passe-t-il ? »
Le prêt reste en `DISBURSING` (issue inconnue). La relance rejoue avec
**la même clé** : FinCore détecte le doublon et renvoie la réponse initiale —
une seule écriture (CA-DSB-01). Le processus de reprise
(`recoverStuckDisbursements`) interroge ensuite
`GET /internal/postings?externalReference=` et finalise localement si le
posting existe (cohérence éventuelle, RG-INT-05).

### Q74. « 409 métier vs 5xx technique : le retry fait la différence ? »
Oui (RG-INT-02) : **jamais de retry sur un 4xx métier** — un
`409 ACCOUNT_NOT_ACTIVE` est définitif, le prêt passe en
`DISBURSEMENT_FAILED` sans échéance, relance manuelle après correction.
Seules les erreurs **techniques** (timeout, 5xx) sur un appel **idempotent**
sont rejouées : 3 tentatives avec backoff exponentiel.

### Q75. « Décris le cycle de vie d'un circuit breaker. »
Après **5 échecs consécutifs** → circuit **ouvert** 30 s : les appels échouent
vite en `CORE_BANKING_UNAVAILABLE` sans toucher FinCore. Après 30 s →
**demi-ouverture** : une tentative pilote ; succès → **fermé**, échec → ouvert
à nouveau. L'horloge est injectée (`Clock`), ce qui rend le test déterministe
(`CircuitBreakerTest`).

### Q76. « Qu'est-ce que la réconciliation quotidienne ? »
Pour chaque écriture financière de la veille, on relit FinCore par
`externalReference` et on compare le montant. Tout écart crée une alerte
`RECON_MISMATCH` dans l'audit — **jamais de correction automatique**
(RG-INT-06, CA-INT-03) : l'humain tranche. Un test injecte volontairement
un montant faussé pour prouver la détection.

### Q77. « À quoi sert le SHA-256 du contrat ? »
L'empreinte est calculée sur le PDF généré à l'approbation et stockée sur
`loan` (`contract_sha256`, validité 7 jours). Au moment de la signature, on
revalide que le PDF servi est exactement celui qui a été approuvé — toute
modification ultérieure casse l'empreinte. Le même principe s'applique aux
documents clients (RG-APP-03) : preuve d'intégrité et de non-répudiation.

---

## 11. Remboursements, risque et rapports (phase L6)

### Q78. « Comment répartis-tu un remboursement sur les échéances ? »
Échéance impayée la plus ancienne d'abord ; dans chaque échéance l'ordre est
**pénalités → assurance → intérêts → capital** (RG-REP-02) ; l'excédent glisse
sur l'échéance suivante et un paiement partiel laisse l'échéance
`PARTIALLY_PAID`. L'algorithme est une fonction pure
(`AllocationPlanner`), donc rejouable à l'identique et testée à la main
(CA-REP-01).

### Q79. « Comment garantis-tu qu'un remboursement rejoué ne débite pas deux fois ? »
Deux niveaux : la `Idempotency-Key` du client, unique en base, fait qu'une
requête rejouée retrouve le même `payment` ; la clé FinCore déterministe
(`lc-rep-{paymentId}`) fait qu'un rejeu après timeout renvoie la réponse
initiale du posting. CA-REP-03 vérifie : une requête rejouée = un débit,
une allocation.

### Q80. « Deux remboursements simultanés sur le même prêt ? »
Verrou pessimiste `SELECT … FOR UPDATE` sur la ligne `loan` (RG-REP-07) :
les écritures sont sérialisées, résultat identique à une exécution
séquentielle. Un verrou applicatif par prêt sérialise en plus l'orchestration
complète (planification → FinCore → application), pour ne pas planifier sur un
état non encore écrit. CA-REP-02 : 20 paiements concurrents, encours baissé
exactement du total alloué, aucune composante sur-payée.

### Q81. « FinCore a exécuté mais le timeout est survenu ? »
Le `payment` reste `PENDING` (issue inconnue). La reprise
(`recoverPendingPayments`) cherche le posting par `externalReference` :
s'il existe, elle finalise localement ; sinon elle rejoue avec **la même clé**
avant de finaliser. Jamais de second débit (RG-INT-05, RG-REP-08).

### Q82. « Comment calcules-tu le DPD et classes-tu un prêt ? »
DPD = jours depuis la plus ancienne échéance non soldée (hors pénalités),
recalculé chaque jour. Classification RG-COL-03 : 0 `PERFORMING`, 1-30
`WATCH`, 31-60 `SUBSTANDARD`, 61-90 `DOUBTFUL`, > 90 `LOSS` et passage en
`DEFAULTED` ; une régularisation complète ramène en `ACTIVE`.

### Q83. « Comment calcules-tu les pénalités sans double comptage ni anatocisme ? »
Cible = `échu impayé × taux journalier × jours imputables` (après grâce),
plafonnée à un pourcentage de l'échu, sans jamais inclure les pénalités dans
la base. On enregistre le **delta** entre la cible et l'accolé déjà dû :
un jour manqué est rattrapé, un rejeu ne crée rien, et chaque accumulation
porte une référence unique `PEN-{échéance}-{date}`.

### Q84. « Comment rends-tu les traitements quotidiens rejouables ? »
La journée est réservée dans `job_run` par `(job_name, business_date)` avec
`ON CONFLICT DO NOTHING` : une seule exécution. En plus, chaque effet porte
une contrainte unitaire : référence de pénalité unique, `(échéance, date)`
unique pour les tentatives, clé idempotente pour les paiements. Rejouer la
journée entière ne double rien (CA-COL-02).

### Q85. « Comment calcules-tu PAR30, PAR90 et les provisions ? »
PAR = encours des prêts dont DPD > 30 (resp. 90) / encours total des prêts
`ACTIVE`+`DEFAULTED`. Provisions = encours par classe × taux paramétrable
(`provision_rate_<CLASSE>`, 1/5/25/50/100 %). CA-RPT-01 vérifie les valeurs à
la main sur un petit portefeuille documenté.

### Q86. « Pourquoi dérive-tu le capital restant du sous-grand-livre ? »
RG-REP-05 : `outstanding_principal = principal − Σ principal remboursé`.
Le grand livre est immuable (trigger), il est donc la source de vérité : on
recalcule après chaque allocation au lieu de décrémenter un compteur, ce qui
rend toute incohérence détectable au lieu d'être propagée.

### Q87. « Comment le scoring utilise-t-il les prêts existants ? »
Les knock-outs `KO-ACTIVE-DEFAULT` / `KO-DPD` et le facteur d'historique
lisent les prêts **du demandeur uniquement** (jamais ceux des autres
clients) : défaut en cours, retard maximal et état du prêt le plus récent
alimentent la décision.

---

## 12. Remboursement anticipé et rééchelonnement (phase L8)

### Q88. « Comment calcules-tu un devis de solde ? »
`capital restant + intérêts courus + pénalités + indemnité` (RG-EAR-01).
Les intérêts courus courent depuis la dernière échéance sur la base
**30/360** (`capital × taux annuel × jours / 360`). L'indemnité =
`taux du produit × capital`, **plafonnée aux intérêts restants** : on ne
facture jamais plus que le manque à gagner réel de la banque.

### Q89. « Que se passe-t-il quand le client solde son prêt ? »
Le posting débite le compte de remboursement du total et crédite portefeuille,
revenus d'intérêts (courus), pénalités et frais (indemnité). Ensuite les
échéances restantes sont annulées (marquées payées, intérêts non courus
abandonnés), une écriture de capital par échéance ramène le sous-grand-livre à
zéro, le prêt passe `CLOSED` et le certificat de solde PDF est généré
(RG-EAR-02).

### Q90. « Comment fonctionne un remboursement partiel ? »
Il passe par le protocole d'allocation normal (3 temps), puis les échéances
**non soldées** sont recalculées sur le capital restant : `REDUCE_TERM` garde la
mensualité et raccourcit la durée, `REDUCE_INSTALLMENT` garde la durée et
allège la mensualité. On réécrit `dû = payé + nouvelle part` : l'historique
déjà payé n'est jamais modifié (RG-EAR-03). Une ligne `early_repayment` unique
par paiement garantit que le recalcul n'est appliqué qu'une fois au rejeu.

### Q91. « Pourquoi 30/360 et pas les jours réels ? »
C'est la convention standard des crédits à échéances mensuelles : chaque mois
vaut 30 jours, ce qui rend les intérêts courus linéaires et reproductibles.
Exemple : du 19/01 au 03/02 = 30 + (3 − 19) = 14 jours.

### Q92. « Comment rééchelonne-t-on un prêt ? »
`POST /loans/{id}/reschedule` par un `CREDIT_MANAGER`, motif obligatoire,
uniquement sur un prêt en retard (RG-RES-01). On recalcule les échéances
restantes sur un terme allongé et/ou un nouveau taux, on marque
`loan.restructured = true` (visible dans les rapports), on passe par
`RESCHEDULED` puis `ACTIVE` et on conserve une ligne `loan_reschedule`
(ancien/nouvel échéancier, ancien/nouveau taux).

### Q93. « Comment garantis-tu qu'un remboursement anticipé rejoué ne débite pas deux fois ? »
Même mécanique qu'en L6 : clé `Idempotency-Key` unique côté paiement et clé
FinCore déterministe (`lc-ear-{paymentId}`). Le contrôle « paiement déjà
existant » est évalué **avant** le contrôle du statut du prêt, sinon un rejeu
après clôture renverrait 409 au lieu de la réponse initiale.

---

## 13. Contre-passation et AML crédit (phase L9)

### Q94. « Comment contre-passes-tu un paiement sans casser le grand livre ? »
On n'efface jamais : le sous-grand-livre est immuable. On ajoute des écritures
`REVERSAL` en `DEBIT` (l'inverse des `CREDIT` du paiement), on remet
`payé = max(0, payé − allocation)` sur les échéances, on re-dérive l'encours
(`capital − Σ principal payé`) et le paiement passe `REVERSED`. Côté FinCore,
un posting `LOAN_REVERSAL` compensatoire débite les comptes système et crédite
le compte client, avec une clé idempotente déterministe.

### Q95. « Comment garantis-tu qu'une contre-passation n'est pas rejouée ? »
Une table `payment_reversal` avec `payment_id UNIQUE` et un statut
`PENDING/COMPLETED/FAILED` : une `PENDING` (panne après exécution FinCore)
est reprise avec la même clé de posting, une `COMPLETED` renvoie 409. La clé
`lc-rev-{paymentId}` garantit qu'un rejeu ne débite jamais deux fois.

### Q96. « Que refuses-tu de contre-passer, et pourquoi ? »
Un paiement qui a soldé le prêt (`CLOSED`) ou un remboursement anticipé total :
il faudrait rouvrir le prêt et reconstituer l'échéancier annulé, ce qui est une
opération comptable à part. On renvoie un `409` explicite plutôt qu'un état
faux. Le statut `REVERSED` est aussi refusé au rejeu de la clé de paiement
d'origine.

### Q97. « Quelles règles AML as-tu implémentées ? »
`LOAN-AML-002` (remboursement total anticipé à moins de 30 jours du
décaissement) et `LOAN-AML-003` (au moins 3 remboursements par des tiers,
acteur différent du client), avec une alerte unique par règle et par prêt.
`LOAN-AML-001` (retrait externe > 90 % dans l'heure) dépend des mouvements du
grand livre FinCore hors LoanCore : documenté comme non calculable localement.

---

## 14. Architecture, calendrier et courus (fin L9)

### Q98. « À quoi sert ArchUnit dans ce projet ? »
À rendre la structure vérifiable : les tests échouent si le domaine importe
Spring ou l'infrastructure, si une entité JPA sort des paquets `domain`, ou si
`java.util.Date` apparaît. C'est ADR-001 rendu exécutable, pas seulement
documenté.

### Q99. « Comment définis-tu le jour métier d'un batch ? »
Le dernier jour ouvré : week-ends et fêtes béninoises (fixes + mobiles issues de
Pâques) exclus. Un batch lancé samedi travaille sur vendredi ; l'idempotence
`job_run` empêche de rejouer la journée. Les échéances contractuelles ne sont
pas décalées.

### Q100. « Pourquoi des courus d'intérêts quotidiens ? »
Pour suivre la créance d'intérêts entre deux échéances :
`encours × taux / 360` par jour, stocké une seule fois par (prêt, date). Le
rapport expose `max(0, Σ courus − Σ intérêts encaissés)`. Le provisionnement
comptabilisé dans FinCore reste hors périmètre (comptes système absents).

---

## 15. Mots-clés à savoir placer

`ACID`, `idempotence`, `partie double`, `verrou pessimiste`,
`SELECT … FOR UPDATE`, `deadlock`, `isolation`, `JWT HS256`,
`Resource Server`, `@PreAuthorize`, `RFC 9457`, `problem+json`,
`Flyway`, `Testcontainers`, `MockMvc`, `BigDecimal`, `N+1`,
`index unique partiel`, `jsonb`, `chaînage de hash`, `moindre privilège`,
`fail fast`, `outbox pattern`, `circuit breaker`, `backoff exponentiel`,
`cohérence éventuelle`, `éventuellement cohérent`, `SHA-256`,
`injection de pannes`, `WireMock`, `allocation en cascade`, `DPD`,
`PAR30`/`PAR90`, `balance âgée`, `provisions`, `classe de risque`,
`job idempotent`, `ON CONFLICT DO NOTHING`, `rattrapage`, `plafond`,
`sous-grand-livre dérivé`, `certificat de solde`, `30/360`,
`intérêts courus`, `indemnité de remboursement anticipé`,
`réduction de durée`, `réduction d'échéance`, `rééchelonnement`,
`restructuration`, `contre-passation`, `écriture compensatoire`,
`AML`, `alerte`, `déduplication`, `ArchUnit`, `règle d'architecture`,
`jour ouvré`, `calendrier bancaire`, `courus d'intérêts`.`
