/**
 * Module <strong>shared</strong> : le socle commun de LoanCore, indépendant du
 * métier du crédit.
 *
 * <ul>
 *   <li>{@code domain} — objets valeur ({@code Money}, {@code Rate},
 *       {@code Currency}), codes d'erreur, exception métier ;</li>
 *   <li>{@code api} — gestion d'erreurs transverse (RFC 9457) ;</li>
 *   <li>{@code infrastructure} — horloge, corrélation, sécurité JWT,
 *       configuration OpenAPI.</li>
 * </ul>
 *
 * <p>Règle d'architecture (ArchUnit, phase L9) : {@code domain} ne dépend
 * jamais de {@code infrastructure} ni des types FinCore.</p>
 */
package com.wince.loancore.shared;
