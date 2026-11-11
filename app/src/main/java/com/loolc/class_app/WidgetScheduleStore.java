package com.loolc.class_app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 小组件共享学校课表和手动课程，按设备日期计算今日与明日安排。 */
final class WidgetScheduleStore {
    private static final Object LOCK = new Object();
    private final SharedPreferences preferences;

    WidgetScheduleStore(Context context) {
        preferences = context.getSharedPreferences("widget_schedule", Context.MODE_PRIVATE);
    }

    void bind(JSONObject meta, long observedAt) {
        synchronized (LOCK) {
            String scope = meta.optString("account") + ":" + meta.optInt("year") + ":" + meta.optInt("term");
            SharedPreferences.Editor edit = preferences.edit();
            if (!scope.equals(preferences.getString("scope", ""))) edit.clear();
            LocalDate observed = Instant.ofEpochMilli(observedAt).atZone(ZoneId.systemDefault()).toLocalDate();
            edit.putString("scope", scope).putString("meta", meta.toString())
                    .putString("monday", observed.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()).apply();
        }
    }

    void publish(JSONObject snapshot) {
        synchronized (LOCK) {
            if (meta() != null) preferences.edit().putString("week:" + snapshot.optInt("week"), snapshot.toString()).apply();
        }
    }

    void publishIfMissing(JSONObject snapshot) {
        synchronized (LOCK) {
            String key = "week:" + snapshot.optInt("week");
            if (preferences.contains(key) || meta() == null) return;
            preferences.edit().putString(key, snapshot.toString()).apply();
        }
    }

    JSONObject snapshot(int week) {
        synchronized (LOCK) {
            String key = "week:" + week;
            try {
                JSONObject snapshot = new JSONObject(preferences.getString(key, ""));
                JSONArray courses = snapshot.optJSONArray("courses");
                if (courses == null) return snapshot;

                JSONArray restored = new JSONArray();
                int labCount = 0;
                boolean changed = false;
                for (int i = 0; i < courses.length(); i++) {
                    JSONObject course = courses.optJSONObject(i);
                    if (course != null && "lab".equals(course.optString("kind"))) {
                        JSONArray segments = course.optJSONArray("segments");
                        int before = restored.length();
                        if (segments != null) {
                            for (int j = 0; j < segments.length(); j++) {
                                JSONObject segment = segments.optJSONObject(j);
                                if (segment != null) restored.put(segment);
                            }
                        }
                        if (restored.length() > before) {
                            labCount += restored.length() - before;
                            changed = true;
                            continue;
                        }
                        labCount++;
                    }
                    restored.put(courses.opt(i));
                }
                if (changed) {
                    snapshot.put("courses", restored);
                    JSONObject sources = snapshot.optJSONObject("sources");
                    JSONObject lab = sources == null ? null : sources.optJSONObject("lab");
                    if (lab != null && lab.optBoolean("ok")) lab.put("count", labCount);
                    preferences.edit().putString(key, snapshot.toString()).apply();
                }
                return snapshot;
            } catch (Exception exception) { return null; }
        }
    }

    void saveManual(JSONObject body) throws Exception {
        synchronized (LOCK) {
            JSONObject meta = meta();
            if (meta == null || !meta.optString("account").equals(body.optString("account"))
                    || meta.optInt("year") != body.optInt("year") || meta.optInt("term") != body.optInt("term")) {
                throw new ApiError("当前课程信息尚未就绪。", 409);
            }
            JSONArray incoming = body.optJSONArray("courses"), accepted = new JSONArray();
            if (incoming == null || incoming.length() > 500) throw new ApiError("课程数据格式不正确。", 400);
            for (int i = 0; i < incoming.length(); i++) {
                JSONObject item = incoming.optJSONObject(i);
                if (item == null || !item.optString("id").startsWith("manual:") || item.optString("name").isEmpty()
                        || item.optString("name").length() > 100 || item.optInt("day") < 1 || item.optInt("day") > 7
                        || item.optInt("start") < 1 || item.optInt("end") < item.optInt("start") || item.optInt("end") > 12
                        || item.optJSONArray("weeks") == null) continue;
                accepted.put(item);
            }
            preferences.edit().putString("manual", accepted.toString()).apply();
        }
    }

    void clear() {
        synchronized (LOCK) { preferences.edit().clear().commit(); }
    }

    JSONObject meta() {
        try { return new JSONObject(preferences.getString("meta", "")); }
        catch (Exception exception) { return null; }
    }

    LocalDate firstWeekMonday() {
        synchronized (LOCK) {
            JSONObject meta = meta();
            if (meta == null) return null;
            try {
                LocalDate reference = LocalDate.parse(preferences.getString("monday", ""));
                return reference.minusWeeks(meta.optInt("currentWeek") - 1L);
            } catch (Exception exception) { return null; }
        }
    }

    int weekFor(LocalDate date) {
        LocalDate firstMonday = firstWeekMonday();
        if (firstMonday == null) return 0;
        LocalDate monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return 1 + (int) ChronoUnit.WEEKS.between(firstMonday, monday);
    }

    Day coursesFor(LocalDate date) {
        return coursesFor(date, LocalDateTime.now());
    }

    Day coursesFor(LocalDate date, LocalDateTime now) {
        synchronized (LOCK) {
            Day result = new Day(date);
            JSONObject meta = meta();
            if (meta == null) return result;
            result.loggedIn = true;
            int week = weekFor(date);
            if (week < 1 || week > meta.optInt("totalWeeks")) {
                result.complete = true;
                return result;
            }
            JSONObject snapshot = snapshot(week);
            if (snapshot != null) {
                JSONObject sources = snapshot.optJSONObject("sources");
                result.complete = sources != null && sourceOk(sources, "theory") && sourceOk(sources, "lab");
            }
            appendCourses(result.all, snapshot, week, date.getDayOfWeek().getValue());
            result.all.sort(Comparator.comparingInt((JSONObject item) -> {
                int[] range = ScheduleClock.range(item);
                return range == null ? Integer.MAX_VALUE : range[0];
            }).thenComparing(item -> item.optString("name")));
            if (date.equals(now.toLocalDate())) {
                boolean hadCourses = !result.all.isEmpty();
                int minutes = now.getHour() * 60 + now.getMinute();
                result.all.removeIf(course -> {
                    int[] range = ScheduleClock.range(course);
                    return range != null && range[1] <= minutes;
                });
                result.finished = hadCourses && result.all.isEmpty();
            } else if (date.isBefore(now.toLocalDate())) {
                result.all.clear();
                result.finished = true;
            }
            return result;
        }
    }

    private void appendCourses(List<JSONObject> courses, JSONObject snapshot, int week, int day) {
        JSONArray school = snapshot == null ? null : snapshot.optJSONArray("courses");
        if (school != null) {
            for (int i = 0; i < school.length(); i++) {
                JSONObject item = school.optJSONObject(i);
                if (item != null && item.optInt("day") == day) courses.add(item);
            }
        }
        try {
            JSONArray manual = new JSONArray(preferences.getString("manual", "[]"));
            for (int i = 0; i < manual.length(); i++) {
                JSONObject item = manual.optJSONObject(i);
                JSONArray weeks = item == null ? null : item.optJSONArray("weeks");
                if (weeks == null || item.optInt("day") != day || !contains(weeks, week)) continue;
                String start = item.optString("timeStart"), end = item.optString("timeEnd");
                courses.add(new JSONObject().put("id", item.optString("id")).put("name", item.optString("name"))
                        .put("day", item.optInt("day")).put("kind", item.optString("kind", "theory"))
                        .put("start", item.optInt("start")).put("end", item.optInt("end"))
                        .put("rooms", new JSONArray().put(item.optString("room")))
                        .put("teachers", new JSONArray().put(item.optString("teacher")))
                        .put("colorIndex", item.optInt("colorIndex", -1))
                        .put("time", start.isEmpty() || end.isEmpty() ? "" : start + "–" + end));
            }
        } catch (Exception ignored) { /* 忽略无法读取的手动课程。 */ }
    }

    private static boolean sourceOk(JSONObject sources, String kind) {
        JSONObject source = sources.optJSONObject(kind);
        return source != null && source.optBoolean("ok");
    }

    private static boolean contains(JSONArray values, int week) {
        for (int i = 0; i < values.length(); i++) if (values.optInt(i) == week) return true;
        return false;
    }

    static final class Day {
        final LocalDate date;
        final List<JSONObject> all = new ArrayList<>();
        boolean loggedIn;
        boolean complete;
        boolean finished;

        Day(LocalDate date) { this.date = date; }

        boolean conflict(JSONObject course) {
            int[] range = ScheduleClock.range(course);
            if (range == null) return false;
            for (JSONObject other : all) {
                int[] otherRange = ScheduleClock.range(other);
                if (other != course && !course.optString("id").equals(other.optString("id")) && otherRange != null
                        && range[0] < otherRange[1] && otherRange[0] < range[1]) return true;
            }
            return false;
        }
    }
}
