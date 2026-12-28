package cn.hometv.vista.calendar;

import java.util.Locale;

/** One day in the Chinese lunisolar calendar, independent of how it was calculated. */
final class LunarDate {
    private static final String[] MONTHS = {
            "正月", "二月", "三月", "四月", "五月", "六月",
            "七月", "八月", "九月", "十月", "冬月", "腊月"
    };
    private static final String[] DIGITS = {"一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
    static final LunarDate UNKNOWN = new LunarDate(0, 0, false);

    final int month;       // 1..12
    final int day;         // 1..30
    final boolean leap;    // 闰月

    LunarDate(int month, int day, boolean leap) {
        this.month = month;
        this.day = day;
        this.leap = leap;
    }

    boolean known() {
        return month >= 1 && month <= 12 && day >= 1 && day <= 30;
    }

    String monthName() {
        return known() ? (leap ? "闰" : "") + MONTHS[month - 1] : "";
    }

    String dayName() {
        if (!known()) return "";
        if (day <= 10) return "初" + DIGITS[day - 1];
        if (day < 20) return "十" + DIGITS[day - 11];
        if (day == 20) return "二十";
        if (day < 30) return "廿" + DIGITS[day - 21];
        return "三十";
    }

    /** e.g. 十月初九, 闰六月初一. */
    String display() {
        return known() ? monthName() + dayName() : "";
    }

    /** Short cell text, e.g. 初九. */
    String shortText() {
        return dayName();
    }

    /** A stable key used by tests and accessible descriptions. */
    String key() {
        return String.format(Locale.ROOT, "%d-%d-%s", month, day, leap ? "leap" : "regular");
    }

    @Override public String toString() {
        return display();
    }
}
