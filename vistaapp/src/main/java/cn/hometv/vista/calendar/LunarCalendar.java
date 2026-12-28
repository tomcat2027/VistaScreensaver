package cn.hometv.vista.calendar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Chinese lunisolar calendar from astronomical new moons and principal solar terms.
 *
 * <p>Why not {@code android.icu.util.ChineseCalendar}? On the tested Android 12 image
 * it places Chinese New Year 2027 on 7 February and 2030 on 3 February; the published
 * dates are 6 February and 3 February respectively. The discrepancy is a full lunar
 * month-boundary day, so no amount of UI work can hide it. This implementation applies
 * the modern Chinese calendar rules directly in China Standard Time:</p>
 *
 * <ul>
 *   <li>a lunar month begins on the day of the astronomical new moon in UTC+8;</li>
 *   <li>month 11 is the month containing the winter solstice;</li>
 *   <li>when a sui contains 13 months, the first month without a principal term
 *       (中气, longitude multiple of 30°) is the leap month.</li>
 * </ul>
 *
 * <p>New moons use the Meeus periodic series (Astronomical Algorithms, chapter 49);
 * principal terms use the already-tested {@link SolarTerms} solar longitude. The
 * resulting month boundaries are tested against known Chinese New Year dates from
 * 2024 through 2035, the 2023 and 2025 leap months, and the government-published
 * 2026/2027 Spring Festival dates. The supported range is 1900–2100; outside it the
 * lunar line is honestly omitted rather than guessed.</p>
 */
final class LunarCalendar {
    static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    static final int MIN_YEAR = 1900;
    static final int MAX_YEAR = 2100;
    private static final int[] PRINCIPAL_LONGITUDES = {
            0, 30, 60, 90, 120, 150, 180, 210, 240, 270, 300, 330
    };
    private static final double SYNODIC_MONTH = 29.530588861;

    private static final class MonthStart {
        final LocalDate start;
        final int month;
        final boolean leap;
        MonthStart(LocalDate start, int month, boolean leap) {
            this.start = start;
            this.month = month;
            this.leap = leap;
        }
    }
    private static final class Sui {
        final List<MonthStart> months;
        Sui(List<MonthStart> months) { this.months = months; }
    }

    /** Small LRU: a month page touches at most three sui values. */
    private final Map<Integer, Sui> cache = new LinkedHashMap<Integer, Sui>(8, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Integer, Sui> eldest) {
            return size() > 8;
        }
    };

    LunarDate lunar(LocalDate date) {
        if (date == null || date.getYear() < MIN_YEAR || date.getYear() > MAX_YEAR) {
            return LunarDate.UNKNOWN;
        }
        Sui previous = sui(date.getYear() - 1);
        Sui current = sui(date.getYear());
        if (previous == null && current == null) return LunarDate.UNKNOWN;
        Sui chosen = current;
        if (current == null || date.isBefore(firstStart(current))) chosen = previous;
        if (chosen == null || chosen.months.isEmpty()) return LunarDate.UNKNOWN;
        if (date.isBefore(chosen.months.get(0).start)) return LunarDate.UNKNOWN;
        for (int i = 0; i < chosen.months.size(); i++) {
            MonthStart month = chosen.months.get(i);
            LocalDate next = i + 1 < chosen.months.size() ? chosen.months.get(i + 1).start : null;
            if (date.isBefore(month.start)) continue;
            if (next != null && !date.isBefore(next)) continue;
            long day = ChronoUnit.DAYS.between(month.start, date) + 1;
            if (day < 1 || day > 30) return LunarDate.UNKNOWN;
            return new LunarDate(month.month, (int) day, month.leap);
        }
        return LunarDate.UNKNOWN;
    }

    void clear() { cache.clear(); }

    private static LocalDate firstStart(Sui sui) {
        return sui.months.get(0).start;
    }

    /**
     * One sui runs from the month containing winter solstice {@code winterYear} to the
     * month containing the next winter solstice. It therefore starts at month 11 and
     * ends at month 10 (12 months) or month 10 after a leap month (13 months).
     */
    private Sui sui(int winterYear) {
        if (winterYear < MIN_YEAR - 1 || winterYear > MAX_YEAR) return null;
        Sui cached = cache.get(winterYear);
        if (cached != null) return cached;
        SolarTerms.Term winter = SolarTerms.compute(winterYear, 270, "冬至", CHINA);
        SolarTerms.Term nextWinter = SolarTerms.compute(winterYear + 1, 270, "冬至", CHINA);
        if (winter == null || nextWinter == null) return null;
        LocalDate start = newMoonOnOrBefore(winter.date);
        LocalDate end = newMoonOnOrBefore(nextWinter.date);
        if (start == null || end == null || !start.isBefore(end)) return null;

        List<LocalDate> starts = new ArrayList<>();
        int estimate = estimateK(start);
        for (int k = estimate - 2; k <= estimate + 18; k++) {
            LocalDate moon = newMoonDate(k);
            if (moon == null) continue;
            if (moon.isBefore(start)) continue;
            if (!moon.isBefore(end)) break;
            if (starts.isEmpty() || !moon.equals(starts.get(starts.size() - 1))) starts.add(moon);
        }
        if (starts.size() < 12 || starts.size() > 13) return null;

        TreeSet<LocalDate> principal = principalTerms(winterYear);
        boolean[] hasPrincipal = new boolean[starts.size()];
        for (int i = 0; i < starts.size(); i++) {
            LocalDate from = starts.get(i);
            LocalDate to = i + 1 < starts.size() ? starts.get(i + 1) : end;
            for (LocalDate term : principal) {
                if (!term.isBefore(from) && term.isBefore(to)) { hasPrincipal[i] = true; break; }
            }
        }
        int leapIndex = -1;
        if (starts.size() == 13) {
            for (int i = 1; i < starts.size(); i++) {
                if (!hasPrincipal[i]) { leapIndex = i; break; }
            }
        }
        List<MonthStart> months = new ArrayList<>(starts.size());
        int label = 11;
        for (int i = 0; i < starts.size(); i++) {
            boolean leap = i == leapIndex;
            if (i == 0) label = 11;
            else if (leap) label = months.get(i - 1).month;
            else label = label % 12 + 1;
            months.add(new MonthStart(starts.get(i), label, leap));
        }
        Sui result = new Sui(months);
        cache.put(winterYear, result);
        return result;
    }

    private TreeSet<LocalDate> principalTerms(int winterYear) {
        TreeSet<LocalDate> result = new TreeSet<>();
        for (int year = winterYear; year <= winterYear + 1; year++) {
            for (int longitude : PRINCIPAL_LONGITUDES) {
                SolarTerms.Term term = SolarTerms.compute(year, longitude, "", CHINA);
                if (term != null) result.add(term.date);
            }
        }
        return result;
    }

    private LocalDate newMoonOnOrBefore(LocalDate date) {
        int estimate = estimateK(date);
        for (int k = estimate + 2; k >= estimate - 4; k--) {
            LocalDate moon = newMoonDate(k);
            if (moon != null && !moon.isAfter(date)) return moon;
        }
        return null;
    }

    private static int estimateK(LocalDate date) {
        double jd = date.atStartOfDay(CHINA).toInstant().toEpochMilli() / 86400000.0 + 2440587.5;
        return (int) Math.floor((jd - 2451550.09766) / SYNODIC_MONTH);
    }

    /** Date of new moon {@code k} in China Standard Time, or null if outside the supported range. */
    static LocalDate newMoonDate(int k) {
        double t = k / 1236.85;
        double jde = 2451550.09766 + SYNODIC_MONTH * k + 0.00015437 * t * t
                - 0.000000150 * t * t * t + 0.00000000073 * t * t * t * t;
        double e = 1 - 0.002516 * t - 0.0000074 * t * t;
        double m = rad(2.5534 + 29.10535670 * k - 0.0000014 * t * t - 0.00000011 * t * t * t);
        double moonAnomaly = rad(201.5643 + 385.81693528 * k + 0.0107582 * t * t
                + 0.00001238 * t * t * t - 0.000000058 * t * t * t * t);
        double f = rad(160.7108 + 390.67050284 * k - 0.0016118 * t * t
                - 0.00000227 * t * t * t + 0.000000011 * t * t * t * t);
        double omega = rad(124.7746 - 1.56375588 * k + 0.0020672 * t * t + 0.00000215 * t * t * t);

        jde += -0.40720 * Math.sin(moonAnomaly)
                + 0.17241 * e * Math.sin(m)
                + 0.01608 * Math.sin(2 * moonAnomaly)
                + 0.01039 * Math.sin(2 * f)
                + 0.00739 * e * Math.sin(moonAnomaly - m)
                - 0.00514 * e * Math.sin(moonAnomaly + m)
                + 0.00208 * e * e * Math.sin(2 * m)
                - 0.00111 * Math.sin(moonAnomaly - 2 * f)
                - 0.00057 * Math.sin(moonAnomaly + 2 * f)
                + 0.00056 * e * Math.sin(2 * moonAnomaly + m)
                - 0.00042 * Math.sin(3 * moonAnomaly)
                + 0.00042 * e * Math.sin(m + 2 * f)
                + 0.00038 * e * Math.sin(m - 2 * f)
                - 0.00024 * e * Math.sin(2 * moonAnomaly - m)
                - 0.00017 * Math.sin(omega)
                - 0.00007 * Math.sin(moonAnomaly + 2 * m)
                + 0.00004 * Math.sin(2 * moonAnomaly - 2 * f)
                + 0.00004 * Math.sin(3 * m)
                + 0.00003 * Math.sin(moonAnomaly + m - 2 * f)
                + 0.00003 * Math.sin(2 * moonAnomaly + 2 * f)
                - 0.00003 * Math.sin(moonAnomaly + m + 2 * f)
                + 0.00003 * Math.sin(moonAnomaly - m + 2 * f)
                - 0.00002 * Math.sin(moonAnomaly - m - 2 * f)
                - 0.00002 * Math.sin(3 * moonAnomaly + m)
                + 0.00002 * Math.sin(4 * moonAnomaly);

        double a1 = rad(299.77 + 0.107408 * k - 0.009173 * t * t);
        double a2 = rad(251.88 + 0.016321 * k);
        double a3 = rad(251.83 + 26.651886 * k);
        double a4 = rad(349.42 + 36.412478 * k);
        double a5 = rad(84.66 + 18.206239 * k);
        double a6 = rad(141.74 + 53.303771 * k);
        double a7 = rad(207.14 + 2.453732 * k);
        double a8 = rad(154.84 + 7.306860 * k);
        double a9 = rad(34.52 + 27.261239 * k);
        double a10 = rad(207.19 + 0.121824 * k);
        double a11 = rad(291.34 + 1.844379 * k);
        double a12 = rad(161.72 + 24.198154 * k);
        double a13 = rad(239.56 + 25.513099 * k);
        double a14 = rad(331.55 + 3.592518 * k);
        jde += 0.000325 * Math.sin(a1) + 0.000165 * Math.sin(a2) + 0.000164 * Math.sin(a3)
                + 0.000126 * Math.sin(a4) + 0.000110 * Math.sin(a5) + 0.000062 * Math.sin(a6)
                + 0.000060 * Math.sin(a7) + 0.000056 * Math.sin(a8) + 0.000047 * Math.sin(a9)
                + 0.000042 * Math.sin(a10) + 0.000040 * Math.sin(a11) + 0.000037 * Math.sin(a12)
                + 0.000035 * Math.sin(a13) + 0.000023 * Math.sin(a14);

        double year = 2000 + k / 12.3685;
        double deltaT = 62.92 + 0.32217 * (year - 2000) + 0.005589 * (year - 2000) * (year - 2000);
        long millis = Math.round((jde - deltaT / 86400.0 - 2440587.5) * 86400000.0);
        try {
            return Instant.ofEpochMilli(millis).atZone(CHINA).toLocalDate();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static double rad(double degrees) {
        return Math.toRadians(degrees);
    }
}
