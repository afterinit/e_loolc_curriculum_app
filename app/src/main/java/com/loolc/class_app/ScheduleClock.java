package com.loolc.class_app;

import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 课程时段解析、节次标准和星号提醒。 */
final class ScheduleClock {
    private static final int[][] TIMES = {{480, 575}, {605, 700}, {840, 935}, {965, 1060}, {1110, 1205}, {1205, 1295}};
    private static final Pattern RANGE = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*[-~～—–至到]\\s*(\\d{1,2}):(\\d{2})");

    static int[] standard(JSONObject course) {
        int start = course.optInt("start"), end = course.optInt("end");
        if (start < 1 || end < start || end > 12) return null;
        return new int[]{TIMES[(start - 1) / 2][0], TIMES[(end - 1) / 2][1]};
    }

    static int[] actual(JSONObject course) {
        Matcher match = RANGE.matcher(course.optString("time").replace('：', ':'));
        if (!match.find()) return null;
        int h1 = Integer.parseInt(match.group(1)), m1 = Integer.parseInt(match.group(2));
        int h2 = Integer.parseInt(match.group(3)), m2 = Integer.parseInt(match.group(4));
        int start = h1 * 60 + m1, end = h2 * 60 + m2;
        return h1 < 24 && h2 < 24 && m1 < 60 && m2 < 60 && end > start ? new int[]{start, end} : null;
    }

    static int[] range(JSONObject course) {
        int[] actual = actual(course);
        return actual == null ? standard(course) : actual;
    }

    static boolean mismatch(JSONObject course) {
        if (course.optString("time").trim().isEmpty()) return false;
        int[] actual = actual(course), expected = standard(course);
        return expected != null && (actual == null || actual[0] != expected[0] || actual[1] != expected[1]);
    }

    static String label(JSONObject course) {
        if (mismatch(course) && actual(course) == null) return course.optString("time") + " *";
        int[] range = range(course);
        if (range == null) return "";
        return clock(range[0]) + "–" + clock(range[1]) + (mismatch(course) ? " *" : "");
    }

    private static String clock(int minutes) {
        return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
    }
}
