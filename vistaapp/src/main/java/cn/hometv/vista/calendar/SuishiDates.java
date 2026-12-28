package cn.hometv.vista.calendar;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;

/** Offline dates for the screensaver. A term theme starts on its local calendar day. */
public final class SuishiDates {
    private static final String STEMS = "甲乙丙丁戊己庚辛壬癸";
    private static final String BRANCHES = "子丑寅卯辰巳午未申酉戌亥";
    private final LunarCalendar lunarCalendar = new LunarCalendar();

    public static final class Day {
        public final String lunar, year, term;
        public final int season, termInSeason;
        public final boolean termDay;
        public final List<String> festivals;

        private Day(String lunar, String year, String term, int season, int termInSeason,
                    boolean termDay, List<String> festivals) {
            this.lunar = lunar;
            this.year = year;
            this.term = term;
            this.season = season;
            this.termInSeason = termInSeason;
            this.termDay = termDay;
            this.festivals = Collections.unmodifiableList(festivals);
        }
    }

    public Day read(LocalDate date, ZoneId zone) {
        LunarDate lunar = lunarCalendar.lunar(date);
        if (!lunar.known()) return new Day("", "", "", 3, 0, false, Collections.emptyList());
        int termIndex = 23;
        SolarTerms.Term today = null;
        for (SolarTerms.Term term : SolarTerms.forYear(date.getYear(), zone).values()) {
            if (!term.date.isAfter(date)) {
                termIndex = termIndex(term.name);
                if (term.date.equals(date)) today = term;
            }
        }
        // SolarTerms orders the terms from 小寒. The four seasons start at 立春 and every
        // sixth term thereafter. Before the first 小寒 the previous year's 冬至 is in effect.
        int sinceSpring = Math.floorMod(termIndex - 2, 24);
        int year = date.getYear();
        if (date.getMonthValue() <= 2 && lunar.month >= 11) year--;
        String month = lunar.month == 11 ? (lunar.leap ? "闰十一月" : "十一月") : lunar.monthName();
        List<String> festivals = CalendarFestivals.lunar(lunar, lunarCalendar.lunar(date.plusDays(1)));
        if (SolarTerms.isQingming(today)) festivals.add(0, "清明节");
        return new Day(month + lunar.dayName(), yearName(year), SolarTerms.NAMES[termIndex],
                sinceSpring / 6, sinceSpring % 6, today != null, festivals);
    }

    private static int termIndex(String name) {
        for (int i = 0; i < SolarTerms.NAMES.length; i++) if (SolarTerms.NAMES[i].equals(name)) return i;
        throw new IllegalArgumentException(name);
    }

    private static String yearName(int year) {
        return "" + STEMS.charAt(Math.floorMod(year - 4, 10))
                + BRANCHES.charAt(Math.floorMod(year - 4, 12)) + "年";
    }

    /** Day/night uses the TV clock and needs no location or network. */
    public static boolean isNight(ZonedDateTime time) {
        return time.getHour() < 6 || time.getHour() >= 18;
    }

    public static ZonedDateTime nextBoundary(ZonedDateTime time) {
        int hour = time.getHour();
        LocalDate date = time.toLocalDate();
        if (hour < 6) return date.atTime(6, 0).atZone(time.getZone());
        if (hour < 18) return date.atTime(18, 0).atZone(time.getZone());
        return date.plusDays(1).atStartOfDay(time.getZone());
    }
}
