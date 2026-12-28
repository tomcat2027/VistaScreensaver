package cn.hometv.vista.calendar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Chinese traditional and common Gregorian festivals. Only dates that are fixed by
 * an unambiguous rule are included. Official statutory holidays and make-up workdays
 * deliberately do not live here: those need a verified annual government schedule and
 * must never be inferred from a weekend or a lunar date.
 */
final class CalendarFestivals {
    private CalendarFestivals() {}

    /** Festivals that belong to one lunar date. */
    static List<String> lunar(LunarDate date, LunarDate nextDay) {
        List<String> result = new ArrayList<>();
        if (date == null || !date.known() || date.leap) return result;
        switch (date.month) {
            case 1:
                if (date.day == 1) result.add("春节");
                if (date.day == 15) result.add("元宵节");
                break;
            case 2:
                if (date.day == 2) result.add("龙抬头");
                break;
            case 5:
                if (date.day == 5) result.add("端午节");
                break;
            case 7:
                if (date.day == 7) result.add("七夕节");
                if (date.day == 15) result.add("中元节");
                break;
            case 8:
                if (date.day == 15) result.add("中秋节");
                break;
            case 9:
                if (date.day == 9) result.add("重阳节");
                break;
            case 10:
                if (date.day == 1) result.add("寒衣节");
                if (date.day == 15) result.add("下元节");
                break;
            case 12:
                if (date.day == 8) result.add("腊八节");
                // 除夕 is the last day of the regular twelfth month, not a fixed day 30:
                // a short twelfth month ends on day 29.
                if (nextDay != null && nextDay.known() && nextDay.month == 1
                        && nextDay.day == 1 && !nextDay.leap) result.add("除夕");
                break;
            default:
                break;
        }
        return result;
    }

    /** Common fixed-date Gregorian festivals. */
    static List<String> solar(LocalDate date) {
        List<String> result = new ArrayList<>();
        int month = date.getMonthValue(), day = date.getDayOfMonth();
        if (month == 1 && day == 1) result.add("元旦");
        if (month == 2 && day == 14) result.add("情人节");
        if (month == 3 && day == 8) result.add("妇女节");
        if (month == 3 && day == 12) result.add("植树节");
        if (month == 5 && day == 1) result.add("劳动节");
        if (month == 5 && day == 4) result.add("青年节");
        if (month == 6 && day == 1) result.add("儿童节");
        if (month == 7 && day == 1) result.add("建党节");
        if (month == 8 && day == 1) result.add("建军节");
        if (month == 9 && day == 10) result.add("教师节");
        if (month == 10 && day == 1) result.add("国庆节");
        if (month == 12 && day == 24) result.add("平安夜");
        if (month == 12 && day == 25) result.add("圣诞节");
        return result;
    }

    /** Everything recognized on one solar date, de-duplicated in display order. */
    static List<String> all(LocalDate date, LunarDate lunar, LunarDate nextLunar, SolarTerms.Term solarTerm) {
        Set<String> result = new LinkedHashSet<>();
        if (SolarTerms.isQingming(solarTerm)) result.add("清明节");
        result.addAll(solar(date));
        result.addAll(lunar(lunar, nextLunar));
        // 清明 is both a solar term and a festival; the list keeps the festival name,
        // while the grid and detail panel know that the term exists separately.
        return new ArrayList<>(result);
    }
}
