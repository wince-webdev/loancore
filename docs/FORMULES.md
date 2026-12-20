# LoanCore — Formules financières (phase L2)

> Chaque formule est écrite ici **avant** son implémentation, avec un exemple
> chiffré vérifiable à la main. L'implémentation est dans
> `simulation/service/AmortizationCalculator.java`, les tests dans
> `simulation/service/AmortizationCalculatorTest.java` (CA-SIM-01..04).
>
> **Conventions générales**
> - Taux et pourcentages toujours en **fractions** : `0.12` = 12 %.
> - Montants jamais en `double` : `BigDecimal`, arrondi `HALF_UP` à
>   l'échelle de la devise (XOF = 0 décimale, EUR/USD = 2).
> - Seule exception (§3.2 du cahier) : le calcul du TEG utilise `double`
>   en interne, converti en `BigDecimal` (échelle 8) à la fin.
> - Intérêt de période : `capital restant × taux mensuel`, arrondi `HALF_UP`.
> - **Dernière échéance ajustée** : elle absorbe l'écart d'arrondi pour que
>   `Σ capital = principal` exactement et capital restant final = 0 (RG-SIM-03).

## 1. Annuité constante (ANNUITY)

Taux mensuel : `i = taux annuel nominal / 12`

```
A = P · i / (1 − (1 + i)^(−n))
```

avec `P` principal, `n` nombre d'échéances d'amortissement. `A` est arrondie
à l'échelle de la devise. Chaque mois : intérêt = capital restant × i,
capital = A − intérêt.

**Exemple (CA-SIM-01)** — P = 1 000 000 XOF, 12 %/an, 12 mois, sans frais ni assurance :

- `i = 0,01` ; `A = 1 000 000 × 0,01 / (1 − 1,01^−12) = 88 848,79 → 88 849 XOF`
- 1re échéance : intérêt 10 000, capital 78 849, restant 921 151
- **Σ intérêts = 66 186 XOF**, Σ capital = 1 000 000 exactement, restant final = 0

Si `i = 0` : `A = P / n`.

## 2. Capital constant (CONSTANT_PRINCIPAL)

```
capital_k = P / n          (arrondi, dernière échéance ajustée)
intérêt_k = capital restant_{k−1} × i       (décroît chaque mois)
```

## 3. In fine (BULLET)

Capital remboursé uniquement à la dernière échéance ; intérêts seuls avant.

## 4. Différé (grace_period_months, RG-SIM-02)

Pendant le différé, seuls les **intérêts sont dus** (et l'assurance) ;
le capital n'est pas amorti. L'échéancier total compte
`grace + term` lignes ; `term` = nombre d'échéances d'amortissement.
Exemple : 12 % sur 1 000 000 avec 2 mois de différé → 2 échéances de
10 000 XOF d'intérêts, puis l'annuité calculée sur `term`.

## 5. Frais de dossier et assurance (RG-SIM-04)

```
frais = clamp(P × frais%, min, max)         (arrondi à l'échelle)
assurance mensuelle = P × assurance annuelle / 12
```

Les frais ne sont **pas** une échéance : ils sont déduits du net versé au
client au décaissement (crédit `LOAN_FEE_INCOME`, RG-DSB-01) et entrent
dans le TEG via le net perçu. L'assurance s'ajoute à chaque échéance.

## 6. Dates d'échéance (RG-SIM-05, CA-SIM-04)

Date de l'échéance k : `firstDueDate.plusMonths(k)`, calculée **depuis
l'ancre** (jamais enchaînée mois par mois). `LocalDate.plusMonths` réduit
au dernier jour du mois si nécessaire :

- décaissement le 31/01 → échéances **28/02** (ou 29/02 bissextile), puis **31/03**…

## 7. TEG — taux effectif global (RG-SIM-06, CA-SIM-02)

Le TEG mensuel `r` est la racine de :

```
P − frais = Σ_k  échéance_totale_k / (1 + r)^k
```

(l'échéance totale = capital + intérêts + assurance ; le différé décale
les versements). Résolution par **bisection** : on double la borne haute
jusqu'à encadrer la racine, puis 200 itérations (tolérance ~1e-12).

```
TEG annuel = (1 + r)^12 − 1
```

**Exemple** — P = 1 000 000, 12 % nominal, 12 mois, frais 1 % (10 000,
dans les bornes 5 000–50 000 de PERSO-STD), assurance 0,6 %/an (500/mois) :

- net perçu = 990 000 ; échéances = annuité 88 849 + 500 = 89 349 (dernière ajustée)
- `r ≈ 0,012488` → **TEG ≈ 16,06 %** > 12 % nominal ✔ (les frais et
  l'assurance augmentent toujours le TEG, CA-SIM-02)

## 8. Plafond d'usure (RG-SIM-07)

Si `TEG > system_param.usury_rate_cap` → offre rejetée
`422 USURY_CAP_EXCEEDED` (détail : `teg`, `usuryRateCap`).
Valeur de seed **0.30 = démonstration uniquement**, à régler par l'ADMIN
selon la réglementation applicable (annexe A du cahier).

## 9. Exemple complet à la main (3 mois, pour révision)

P = 300 000 XOF, 12 %/an (i = 1 %), 3 mois ANNUITY, assurance 0,6 %/an
(150/mois), frais 1 % = 3 000 (clampé entre 5 000 et 50 000 → voir §5 :
300 000 × 1 % = 3 000 < min 5 000 → **frais = 5 000**).

`A = 300 000 × 0,01 / (1 − 1,01^−3) = 102 006,63 → 102 007`

| N° | Restant début | Intérêt | Capital | Assurance | Total | Restant fin |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 300 000 | 3 000 | 99 007 | 150 | 102 157 | 200 993 |
| 2 | 200 993 | 2 010 | 99 997 | 150 | 102 157 | 100 996 |
| 3 | 100 996 | 1 010 | 100 996 | 150 | 102 156 | 0 |

Σ capital = 300 000 ✔ · Σ intérêts = 6 020 · coût total = 6 020 + 450 + 5 000 = 11 470.

## 10. Taux d'endettement et capacité (scoring, L4 — RG-SCO-06)

```
DTI = (autres charges mensuelles + échéance totale du nouveau prêt) / revenu net mensuel
```

- knock-out `KO-DTI` si DTI > plafond dur (`dti_hard_cap`, 50 % par défaut) ;
- **montant maximal éligible** : plus grand multiple du pas (10 000 XOF)
  dont le DTI ≤ plafond produit (`dti_product_cap`, 33 % par défaut),
  l'échéance étant recalculée par le moteur de simulation pour chaque
  candidat (recherche dichotomique) ;
- exemple : revenu 300 000, charges 0, échéance visée 130 600 →
  DTI = 43,5 % (< 50 %, pas de KO) mais > 33 % → contre-proposition au
  montant dont l'échéance ≤ 99 000 (33 % × 300 000).

## 11. Allocation d'un remboursement (L6 — RG-REP-02)

```
pour chaque échéance non soldée, par numéro croissant :
    pénalités → assurance → intérêts → capital
montant restant sur l'échéance suivante dès qu'une composante est soldée
```

Chaque composante est plafonnée à son reste dû (`dû - payé`, jamais négatif) :
`Σ allocations = montant payé` exactement, et un paiement partiel laisse
l'échéance `PARTIALLY_PAID`.

**Exemple (CA-REP-01)** — échéance n° 1 : capital 78 849, intérêts 10 000,
pénalité 500 ; échéance n° 2 : capital 80 000, intérêts 9 000. Paiement
**100 000** :

| Échéance | Pénalité | Assurance | Intérêts | Capital |
|---|---:|---:|---:|---:|
| 1 | 500 | 0 | 10 000 | 78 849 |
| 2 | 0 | 0 | 9 000 | 1 651 |

Échéance 1 soldée (89 349), excédent 10 651 imputé à l'échéance 2.

## 12. Pénalité de retard (L6 — RG-COL-02)

```
jours imputables   = jours de retard - penalty_grace_days   (si > 0)
pénalité cible     = échu impayé × taux journalier × jours imputables
pénalité due       = min(cible, échu impayé × late_penalty_cap_percent)
delta enregistré   = pénalité due - déjà accumulée          (si > 0)
```

- **Pas d'anatocisme** : la base est l'échu impayé (capital + intérêts +
  assurance + frais restants), jamais les pénalités déjà accumulées.
- La cible est **recalculée** à chaque exécution : un jour non traité est
  rattrapé le lendemain ; une même journée ne peut pas être comptée deux fois
  (référence `PEN-{échéance}-{date}` + `job_run`).
- Plafond calculé en arrondi **DOWN** pour ne jamais le dépasser.

**Exemple** — échu 89 349, taux 0,1 %/j, grâce 3 j, plafond 10 %, J = 10 :

- jours imputables = 7 ; cible = 89 349 × 0,001 × 7 = 625,443 → **625**
- plafond = 89 349 × 0,10 = **8 934** (atteint vers J = 103, puis stable)

## 13. PAR, balance âgée et provisions (L6 — RG-RPT-02/03/04)

```
encours total   = Σ capital restant dû des prêts ACTIVE + DEFAULTED
PAR30 (resp. 90) = encours des prêts dont DPD > 30 (resp. 90) / encours total
provision classe = encours de la classe × provision_rate_<CLASSE>
```

Balance âgée : tranches `0`, `1-30`, `31-60`, `61-90`, `>90` sur le DPD.
Taux de provision (paramétrables, V7) : 1 %, 5 %, 25 %, 50 %, 100 %.

**Exemple (CA-RPT-01)** :

| Prêt | Encours | DPD | Classe | Provision |
|---|---:|---:|---|---:|
| A | 1 000 000 | 0 | PERFORMING | 10 000 |
| B | 500 000 | 45 | SUBSTANDARD | 125 000 |
| C | 300 000 | 100 | LOSS | 300 000 |

Encours total = **1 800 000** · PAR30 = 800 000 / 1 800 000 = **44,4444 %**
· PAR90 = 300 000 / 1 800 000 = **16,6667 %** · provisions = **435 000**.

## 14. Devis de solde et recalcul d'échéancier (L8 — RG-EAR-01/03)

```
intérêts courus = capital restant × taux annuel × jours30/360 / 360
indemnité       = min(taux anticipé du produit × capital, Σ intérêts restants)
devis total     = capital + intérêts courus + pénalités + indemnité
```

**Jours 30/360** : chaque mois compte 30 jours et le 31 est ramené au 30.

```
jours = (année2-année1)×360 + (mois2-mois1)×30 + (min(j2,30) - min(j1,30))
```

- Exemple : 19/01 → 03/02 = 30 + (3 - 19) = **14 jours**.
- La date d'ancrage est la dernière échéance ≤ date du devis (ou le
  décaissement) : les intérêts courent depuis la dernière échéance.
- **Indemnité plafonnée** aux intérêts restants : on ne fait jamais payer
  plus que le manque à gagner réel de la banque.

**Remboursement partiel** : après l'allocation normale, chaque échéance non
soldée est réécrite `dû = payé + part recalculée` sur le capital restant :

- `REDUCE_TERM` : mensualité maintenue → le nombre d'échéances diminue
  (les dernières sont annulées, dû ramené au payé) ;
- `REDUCE_INSTALLMENT` : même nombre d'échéances → mensualité réduite.

Dans les deux cas : `Σ capital dû = capital initial` et
`Σ capital restant = encours` (RG-REP-05), donc solder le reste mène à 0.

## 15. Contre-passation et seuils AML (L9)

**Contre-passation** = même montant, sens inverse :

```
FinCore  : LOAN_REVERSAL - débit des comptes système, crédit du compte client
local    : écritures REVERSAL en DEBIT (Σ = montant payé)
           payé' = max(0, payé − allocation)   puis encours re-dérivé
```

Aucune ligne du sous-grand-livre n'est supprimée (trigger d'immuabilité) : la
somme des écritures par composante revient simplement à zéro.

**Seuils AML** (une alerte par règle et par prêt) :

| Règle | Condition |
|---|---|
| `LOAN-AML-002` | remboursement **total anticipé** à moins de 30 jours du décaissement |
| `LOAN-AML-003` | au moins **3 remboursements par des tiers** (acteur ≠ client) sur le prêt |
| `LOAN-AML-001` | retrait externe > 90 % dans l'heure - dépend du grand livre FinCore, non calculé ici |

## 16. Courus quotidiens et calendrier bancaire (L9)

```
couru du jour      = encours × taux annuel / 360      (une ligne par prêt et par date)
créance d'intérêts = max(0, Σ courus − Σ intérêts encaissés)
```

- Le couru est arrondi à l'échelle de la devise (`HALF_UP`), stocké dans
  `interest_accrual` avec `UNIQUE (loan_id, accrual_date)` : rejouer la journée
  ne double rien.
- **Jour métier** = dernier jour ouvré : week-ends exclus, fêtes fixes
  béninoises (1/1, 10/1, 1/5, 1/8, 15/8, 1/11, 25/12) et fêtes mobiles issues
  de Pâques (lundi de Pâques +1, Ascension +39, Pentecôte +50). Les fêtes
  lunaires ne sont pas calculées.
- Les dates d'échéance du contrat ne sont **pas** décalées par le calendrier.
