package com.wince.loancore.shared.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calendrier bancaire (L9) : week-ends et fêtes légales du Bénin / zone UEMOA.
 *
 * <p>Utilisé pour déterminer le <strong>jour métier</strong> des traitements
 * planifiés : un batch lancé un samedi ou un jour férié travaille sur le
 * dernier jour ouvré (et l'idempotence {@code job_run} évite tout doublon).
 * Les dates contractuelles des échéances ne sont pas décalées : elles restent
 * celles du contrat.</p>
 *
 * <p>Les fêtes lunaires (Maouloud, Ramadan, Tabaski) varient selon
 * l'observation et ne sont pas calculées ici : elles relèveraient d'un
 * paramétrage administrateur.</p>
 */
public final class BusinessCalendar {

    private static final Map<Integer, Set<LocalDate>> CACHE = new ConcurrentHashMap<>();

    private BusinessCalendar() {
    }

    public static boolean isWeekend(LocalDate date) {
        return date.getDayOfWeek() == DayOfWeek.SATURDAY
                || date.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /**
     * Fêtes légales calculables d'une année : civiles fixes + fêtes mobiles
     * dérivées de Pâques (lundi de Pâques, Ascension, lundi de Pentecôte).
     */
    public static Set<LocalDate> holidays(int year) {
        return CACHE.computeIfAbsent(year, y -> {
            LocalDate easter = easterSunday(y);
            Set<LocalDate> days = new LinkedHashSet<>();
            days.add(LocalDate.of(y, 1, 1));   // Nouvel An
            days.add(LocalDate.of(y, 1, 10));  // Fête du Vodoun
            days.add(easter.plusDays(1));      // Lundi de Pâques
            days.add(LocalDate.of(y, 5, 1));   // Fête du Travail
            days.add(easter.plusDays(39));     // Ascension
            days.add(easter.plusDays(50));     // Lundi de Pentecôte
            days.add(LocalDate.of(y, 8, 1));   // Fête nationale (indépendance)
            days.add(LocalDate.of(y, 8, 15));  // Assomption
            days.add(LocalDate.of(y, 11, 1));  // Toussaint
            days.add(LocalDate.of(y, 12, 25)); // Noël
            return Set.copyOf(days);
        });
    }

    public static boolean isBusinessDay(LocalDate date) {
        return !isWeekend(date) && !holidays(date.getYear()).contains(date);
    }

    /** Premier jour ouvré strictement après {@code date}. */
    public static LocalDate nextBusinessDay(LocalDate date) {
        LocalDate candidate = date.plusDays(1);
        while (!isBusinessDay(candidate)) {
            candidate = candidate.plusDays(1);
        }
        return candidate;
    }

    /** {@code date} si ouvrée, sinon le jour ouvré précédent. */
    public static LocalDate previousOrSameBusinessDay(LocalDate date) {
        LocalDate candidate = date;
        while (!isBusinessDay(candidate)) {
            candidate = candidate.minusDays(1);
        }
        return candidate;
    }

    /** Dimanche de Pâques (algorithme grégorien anonyme). */
    public static LocalDate easterSunday(int year) {
        int a = year % 19;
        int b = year / 100;
        int c = year % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int month = (h + l - 7 * m + 114) / 31;
        int day = ((h + l - 7 * m + 114) % 31) + 1;
        return LocalDate.of(year, month, day);
    }
}
