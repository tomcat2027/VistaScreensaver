package cn.hometv.vista.calendar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The 24 Chinese solar terms for a Gregorian year.
 *
 * <p>The terms are defined by the apparent geocentric longitude of the Sun: 春分 is 0°,
 * 清明 15°, and so on through 冬至 270°. The instant is found from a low-precision solar
 * position (Meeus, <i>Astronomical Algorithms</i>, chapter 25), then reduced to a calendar
 * date in the device's current time zone. Its error is far below one day; the date is
 * therefore stable for a television in any normal time zone, unlike a hard-coded day
 * table that silently drifts across years.</p>
 *
 * <p>No Android or ICU type is used here, so the same code is exercised by JVM tests.</p>
 */
final class SolarTerms {
    static final String[] NAMES = {
            "小寒", "大寒", "立春", "雨水", "惊蛰", "春分",
            "清明", "谷雨", "立夏", "小满", "芒种", "夏至",
            "小暑", "大暑", "立秋", "处暑", "白露", "秋分",
            "寒露", "霜降", "立冬", "小雪", "大雪", "冬至"
    };
    /** Qingming is both a solar term and a festival; keep that fact on the term data, not on UI copy. */
    static final int QINGMING_INDEX = 6;
    static boolean isQingming(Term term) {
        return term != null && NAMES[QINGMING_INDEX].equals(term.name);
    }

    /** Matching solar longitudes, already ordered by calendar date. */
    static final int[] LONGITUDES = {
            285, 300, 315, 330, 345, 0,
            15, 30, 45, 60, 75, 90,
            105, 120, 135, 150, 165, 180,
            195, 210, 225, 240, 255, 270
    };

    static final class Term {
        final String name;
        final LocalDate date;
        final Instant instant;
        Term(String name, LocalDate date, Instant instant) {
            this.name = name;
            this.date = date;
            this.instant = instant;
        }
        String timeText(ZoneId zone) {
            ZonedDateTime local = instant.atZone(zone);
            return String.format(java.util.Locale.CHINA, "%02d:%02d", local.getHour(), local.getMinute());
        }
    }

    private static final Map<String, Map<LocalDate, Term>> years =
            new LinkedHashMap<String, Map<LocalDate, Term>>(8, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, Map<LocalDate, Term>> eldest) {
                    return size() > 4;
                }
            };

    private SolarTerms() {}

    /** Terms of one Gregorian year, keyed by the local date on which they occur. */
    static synchronized Map<LocalDate, Term> forYear(int year, ZoneId zone) {
        String key = year + "/" + zone.getId();
        Map<LocalDate, Term> cached = years.get(key);
        if (cached != null) return cached;
        Map<LocalDate, Term> result = new LinkedHashMap<>();
        for (int i = 0; i < NAMES.length; i++) {
            Term term = compute(year, LONGITUDES[i], NAMES[i], zone);
            if (term != null) result.put(term.date, term);
        }
        cached = Collections.unmodifiableMap(result);
        years.put(key, cached);
        return cached;
    }

    /** The term on {@code date}, or null for an ordinary day. */
    static Term forDate(LocalDate date, ZoneId zone) {
        return forYear(date.getYear(), zone).get(date);
    }

    /**
     * Instant at which the apparent solar longitude reaches {@code longitude} for the
     * supplied Gregorian year. The estimate is intentionally rough; a bracketed bisection
     * then converges on the exact crossing within the same few days.
     */
    static Term compute(int year, int longitude, String name, ZoneId zone) {
        // 春分 is the anchor for the solar-longitude sequence. Terms before it
        // (立春 … 惊蛰 and 小寒/大寒) belong to the same Gregorian year but fall
        // earlier, so their estimate moves back one year.
        double offsetDays = (longitude / 15.0) * 15.2184;
        if (longitude >= 285) offsetDays -= 365.2422;
        LocalDate estimate = LocalDate.of(year, 3, 20).plusDays(Math.round(offsetDays));
        // Start/end are local midday so a term just after local midnight is still
        // bracketed by the same calendar date.
        long start = estimate.minusDays(4).atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
        long end = estimate.plusDays(4).atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
        double startDelta = delta(start, longitude);
        double endDelta = delta(end, longitude);
        if (!(startDelta < 0 && endDelta > 0)) {
            // A wider window costs nothing and covers a leap-year/zone edge where the
            // estimate lands one day outside the first bracket.
            start = estimate.minusDays(8).atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
            end = estimate.plusDays(8).atTime(12, 0).atZone(zone).toInstant().toEpochMilli();
            startDelta = delta(start, longitude);
            endDelta = delta(end, longitude);
            if (!(startDelta < 0 && endDelta > 0)) return null;
        }
        for (int i = 0; i < 48; i++) {
            long middle = start + (end - start) / 2;
            if (delta(middle, longitude) < 0) start = middle; else end = middle;
        }
        Instant instant = Instant.ofEpochMilli(start);
        return new Term(name, instant.atZone(zone).toLocalDate(), instant);
    }

    /** Signed longitude difference in (-180, 180], so 359° is close to 0°. */
    private static double delta(long epochMillis, int longitude) {
        double actual = solarLongitude(epochMillis / 86400000.0 + 2440587.5);
        double difference = ((actual - longitude) % 360 + 540) % 360 - 180;
        return difference;
    }

    /**
     * Apparent geocentric solar longitude in degrees, Meeus low-precision series.
     * Accuracy is about 0.01°, i.e. a few minutes of time, which cannot move the
     * date unless a term falls within minutes of local midnight.
     */
    static double solarLongitude(double julianDay) {
        double t = (julianDay - 2451545.0) / 36525.0;
        double meanLongitude = 280.46646 + 36000.76983 * t + 0.0003032 * t * t;
        double meanAnomaly = 357.52911 + 35999.05029 * t - 0.0001537 * t * t;
        double m = Math.toRadians(meanAnomaly);
        double center = (1.914602 - 0.004817 * t - 0.000014 * t * t) * Math.sin(m)
                + (0.019993 - 0.000101 * t) * Math.sin(2 * m)
                + 0.000289 * Math.sin(3 * m);
        double trueLongitude = meanLongitude + center;
        double omega = Math.toRadians(125.04 - 1934.136 * t);
        double apparent = trueLongitude - 0.00569 - 0.00478 * Math.sin(omega);
        return ((apparent % 360) + 360) % 360;
    }

    /** Julian day for a local date at 12:00, used only by tests and diagnostics. */
    static double noonJulianDay(LocalDate date, ZoneId zone) {
        return date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli() / 86400000.0 + 2440587.5;
    }

    /** Human-readable instant, e.g. 2026-11-07 12:04. */
    static String describe(int year, String name, ZoneId zone) {
        for (Term term : forYear(year, zone).values()) {
            if (term.name.equals(name)) {
                LocalDateTime local = LocalDateTime.ofInstant(term.instant, zone);
                return String.format(java.util.Locale.CHINA, "%04d-%02d-%02d %02d:%02d",
                        local.getYear(), local.getMonthValue(), local.getDayOfMonth(),
                        local.getHour(), local.getMinute());
            }
        }
        return "";
    }
}
