# LoanCore ‚Äî Formules financi√®res (phase L2)

> Chaque formule est √©crite ici **avant** son impl√©mentation, avec un exemple
> chiffr√© v√©rifiable √† la main. L'impl√©mentation est dans
> `simulation/service/AmortizationCalculator.java`, les tests dans
> `simulation/service/AmortizationCalculatorTest.java` (CA-SIM-01..04).
>
> **Conventions g√©n√©rales**
> - Taux et pourcentages toujours en **fractions** : `0.12` = 12 %.
> - Montants jamais en `double` : `BigDecimal`, arrondi `HALF_UP` √†
>   l'√©chelle de la devise (XOF = 0 d√©cimale, EUR/USD = 2).
> - Seule exception (¬ß3.2 du cahier) : le calcul du TEG utilise `double`
>   en interne, converti en `BigDecimal` (√©chelle 8) √† la fin.
> - Int√©r√™t de p√©riode : `capital restant √ó taux mensuel`, arrondi `HALF_UP`.
> - **Derni√®re √©ch√©ance ajust√©e** : elle absorbe l'√©cart d'arrondi pour que
>   `Œ£ capital = principal` exactement et capital restant final = 0 (RG-SIM-03).

## 1. Annuit√© constante (ANNUITY)

Taux mensuel : `i = taux annuel nominal / 12`

```
A = P ¬∑ i / (1 ‚àí (1 + i)^(‚àín))
```

avec `P` principal, `n` nombre d'√©ch√©ances d'amortissement. `A` est arrondie
√† l'√©chelle de la devise. Chaque mois : int√©r√™t = capital restant √ó i,
capital = A ‚àí int√©r√™t.

**Exemple (CA-SIM-01)** ‚Äî P = 1 000 000 XOF, 12 %/an, 12 mois, sans frais ni assurance :

- `i = 0,01` ; `A = 1 000 000 √ó 0,01 / (1 ‚àí 1,01^‚àí12) = 88 848,79 ‚Üí 88 849 XOF`
- 1re √©ch√©ance : int√©r√™t 10 000, capital 78 849, restant 921 151
- **Œ£ int√©r√™ts = 66 186 XOF**, Œ£ capital = 1 000 000 exactement, restant final = 0

Si `i = 0` : `A = P / n`.

## 2. Capital constant (CONSTANT_PRINCIPAL)

```
capital_k = P / n          (arrondi, derni√®re √©ch√©ance ajust√©e)
int√©r√™t_k = capital restant_{k‚àí1} √ó i       (d√©cro√Æt chaque mois)
```

## 3. In fine (BULLET)

Capital rembours√© uniquement √† la derni√®re √©ch√©ance ; int√©r√™ts seuls avant.

## 4. Diff√©r√© (grace_period_months, RG-SIM-02)

Pendant le diff√©r√©, seuls les **int√©r√™ts sont dus** (et l'assurance) ;
le capital n'est pas amorti. L'√©ch√©ancier total compte
`grace + term` lignes ; `term` = nombre d'√©ch√©ances d'amortissement.
Exemple : 12 % sur 1 000 000 avec 2 mois de diff√©r√© ‚Üí 2 √©ch√©ances de
10 000 XOF d'int√©r√™ts, puis l'annuit√© calcul√©e sur `term`.

## 5. Frais de dossier et assurance (RG-SIM-04)

```
frais = clamp(P √ó frais%, min, max)         (arrondi √† l'√©chelle)
assurance mensuelle = P √ó assurance annuelle / 12
```

Les frais ne sont **pas** une √©ch√©ance : ils sont d√©duits du net vers√© au
client au d√©caissement (cr√©dit `LOAN_FEE_INCOME`, RG-DSB-01) et entrent
dans le TEG via le net per√ßu. L'assurance s'ajoute √† chaque √©ch√©ance.

## 6. Dates d'√©ch√©ance (RG-SIM-05, CA-SIM-04)

Date de l'√©ch√©ance k : `firstDueDate.plusMonths(k)`, calcul√©e **depuis
l'ancre** (jamais encha√Æn√©e mois par mois). `LocalDate.plusMonths` r√©duit
au dernier jour du mois si n√©cessaire :

- d√©caissement le 31/01 ‚Üí √©ch√©ances **28/02** (ou 29/02 bissextile), puis **31/03**‚Ä¶

## 7. TEG ‚Äî taux effectif global (RG-SIM-06, CA-SIM-02)

Le TEG mensuel `r` est la racine de :

```
P ‚àí frais = Œ£_k  √©ch√©ance_totale_k / (1 + r)^k
```

(l'√©ch√©ance totale = capital + int√©r√™ts + assurance ; le diff√©r√© d√©cale
les versements). R√©solution par **bisection** : on double la borne haute
jusqu'√† encadrer la racine, puis 200 it√©rations (tol√©rance ~1e-12).

```
TEG annuel = (1 + r)^12 ‚àí 1
```

**Exemple** ‚Äî P = 1 000 000, 12 % nominal, 12 mois, frais 1 % (10 000,
dans les bornes 5 000‚Äì50 000 de PERSO-STD), assurance 0,6 %/an (500/mois) :

- net per√ßu = 990 000 ; √©ch√©ances = annuit√© 88 849 + 500 = 89 349 (derni√®re ajust√©e)
- `r ‚âà 0,012488` ‚Üí **TEG ‚âà 16,06 %** > 12 % nominal ‚úî (les frais et
  l'assurance augmentent toujours le TEG, CA-SIM-02)

## 8. Plafond d'usure (RG-SIM-07)

Si `TEG > system_param.usury_rate_cap` ‚Üí offre rejet√©e
`422 USURY_CAP_EXCEEDED` (d√©tail : `teg`, `usuryRateCap`).
Valeur de seed **0.30 = d√©monstration uniquement**, √† r√©gler par l'ADMIN
selon la r√©glementation applicable (annexe A du cahier).

## 9. Exemple complet √† la main (3 mois, pour r√©vision)

P = 300 000 XOF, 12 %/an (i = 1 %), 3 mois ANNUITY, assurance 0,6 %/an
(150/mois), frais 1 % = 3 000 (clamp√© entre 5 000 et 50 000 ‚Üí voir ¬ß5 :
300 000 √ó 1 % = 3 000 < min 5 000 ‚Üí **frais = 5 000**).

`A = 300 000 √ó 0,01 / (1 ‚àí 1,01^‚àí3) = 102 006,63 ‚Üí 102 007`

| N¬∞ | Restant d√©but | Int√©r√™t | Capital | Assurance | Total | Restant fin |
|---:|---:|---:|---:|---:|---:|---:|
| 1 | 300 000 | 3 000 | 99 007 | 150 | 102 157 | 200 993 |
| 2 | 200 993 | 2 010 | 99 997 | 150 | 102 157 | 100 996 |
| 3 | 100 996 | 1 010 | 100 996 | 150 | 102 156 | 0 |

Œ£ capital = 300 000 ‚úî ¬∑ Œ£ int√©r√™ts = 6 020 ¬∑ co√ªt total = 6 020 + 450 + 5 000 = 11 470.

## 10. Taux d'endettement et capacit√© (scoring, L4 ‚Äî RG-SCO-06)

```
DTI = (autres charges mensuelles + √©ch√©ance totale du nouveau pr√™t) / revenu net mensuel
```

- knock-out `KO-DTI` si DTI > plafond dur (`dti_hard_cap`, 50 % par d√©faut) ;
- **montant maximal √©ligible** : plus grand multiple du pas (10 000 XOF)
  dont le DTI ‚â§ plafond produit (`dti_product_cap`, 33 % par d√©faut),
  l'√©ch√©ance √©tant recalcul√©e par le moteur de simulation pour chaque
  candidat (recherche dichotomique) ;
- exemple : revenu 300 000, charges 0, √©ch√©ance vis√©e 130 600 ‚Üí
  DTI = 43,5 % (< 50 %, pas de KO) mais > 33 % ‚Üí contre-proposition au
  montant dont l'√©ch√©ance ‚â§ 99 000 (33 % √ó 300 000).

## 11. Allocation d'un remboursement (L6 ó RG-REP-02)

```
pour chaque ÈchÈance non soldÈe, par numÈro croissant :
    pÈnalitÈs ? assurance ? intÈrÍts ? capital
montant restant sur l'ÈchÈance suivante dËs qu'une composante est soldÈe
```

Chaque composante est plafonnÈe ‡ son reste d˚ (`d˚ - payÈ`, jamais nÈgatif) :
`S allocations = montant payÈ` exactement, et un paiement partiel laisse
l'ÈchÈance `PARTIALLY_PAID`.

**Exemple (CA-REP-01)** ó ÈchÈance n∞ 1 : capital 78 849, intÈrÍts 10 000,
pÈnalitÈ 500 ; ÈchÈance n∞ 2 : capital 80 000, intÈrÍts 9 000. Paiement
**100 000** :

| …chÈance | PÈnalitÈ | Assurance | IntÈrÍts | Capital |
|---|---:|---:|---:|---:|
| 1 | 500 | 0 | 10 000 | 78 849 |
| 2 | 0 | 0 | 9 000 | 1 651 |

…chÈance 1 soldÈe (89 349), excÈdent 10 651 imputÈ ‡ l'ÈchÈance 2.

## 12. PÈnalitÈ de retard (L6 ó RG-COL-02)

```
jours imputables   = jours de retard - penalty_grace_days   (si > 0)
pÈnalitÈ cible     = Èchu impayÈ ◊ taux journalier ◊ jours imputables
pÈnalitÈ due       = min(cible, Èchu impayÈ ◊ late_penalty_cap_percent)
delta enregistrÈ   = pÈnalitÈ due - dÈj‡ accumulÈe          (si > 0)
```

- **Pas d'anatocisme** : la base est l'Èchu impayÈ (capital + intÈrÍts +
  assurance + frais restants), jamais les pÈnalitÈs dÈj‡ accumulÈes.
- La cible est **recalculÈe** ‡ chaque exÈcution : un jour non traitÈ est
  rattrapÈ le lendemain ; une mÍme journÈe ne peut pas Ítre comptÈe deux fois
  (rÈfÈrence `PEN-{ÈchÈance}-{date}` + `job_run`).
- Plafond calculÈ en arrondi **DOWN** pour ne jamais le dÈpasser.

**Exemple** ó Èchu 89 349, taux 0,1 %/j, gr‚ce 3 j, plafond 10 %, J = 10 :

- jours imputables = 7 ; cible = 89 349 ◊ 0,001 ◊ 7 = 625,443 ? **625**
- plafond = 89 349 ◊ 0,10 = **8 934** (atteint vers J = 103, puis stable)

## 13. PAR, balance ‚gÈe et provisions (L6 ó RG-RPT-02/03/04)

```
encours total   = S capital restant d˚ des prÍts ACTIVE + DEFAULTED
PAR30 (resp. 90) = encours des prÍts dont DPD > 30 (resp. 90) / encours total
provision classe = encours de la classe ◊ provision_rate_<CLASSE>
```

Balance ‚gÈe : tranches `0`, `1-30`, `31-60`, `61-90`, `>90` sur le DPD.
Taux de provision (paramÈtrables, V7) : 1 %, 5 %, 25 %, 50 %, 100 %.

**Exemple (CA-RPT-01)** :

| PrÍt | Encours | DPD | Classe | Provision |
|---|---:|---:|---|---:|
| A | 1 000 000 | 0 | PERFORMING | 10 000 |
| B | 500 000 | 45 | SUBSTANDARD | 125 000 |
| C | 300 000 | 100 | LOSS | 300 000 |

Encours total = **1 800 000** ∑ PAR30 = 800 000 / 1 800 000 = **44,4444 %**
∑ PAR90 = 300 000 / 1 800 000 = **16,6667 %** ∑ provisions = **435 000**.
