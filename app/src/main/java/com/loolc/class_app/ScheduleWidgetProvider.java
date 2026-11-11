package com.loolc.class_app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Build;
import android.net.Uri;
import android.util.Log;
import android.util.SizeF;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

/** 4×2 桌面课表：今日剩余课程与明日安排支持滚动查看。 */
public final class ScheduleWidgetProvider extends AppWidgetProvider {
    private static final String BOUNDARY = "com.loolc.class_app.WIDGET_BOUNDARY";
    static final int COURSE_ROW_TYPES = 2;
    private static final int[][] LIGHT = {
            {0xffedf2fa, 0xff344d70}, {0xffedf4ef, 0xff3c6548}, {0xfff1edf8, 0xff6b5189},
            {0xfffaf3e7, 0xff80673b}, {0xffeaf4f4, 0xff3e7377}, {0xfff2f3e8, 0xff6b723e},
            {0xffeef0f9, 0xff56638e}, {0xfff6eef6, 0xff80598a}, {0xffeaf3fa, 0xff3d6c88}, {0xfff5efe7, 0xff7d6749}};
    private static final int[][] DARK = {
            {0xff172130, 0xffd7e5f8}, {0xff17261e, 0xffdaeedf}, {0xff241d32, 0xffeadff8},
            {0xff2b2418, 0xfff2e6c9}, {0xff15282a, 0xffd4ecee}, {0xff25291a, 0xffe8edce},
            {0xff1d2234, 0xffe1e7fc}, {0xff2b1e2d, 0xfff0ddf3}, {0xff182733, 0xffdaedf9}, {0xff292218, 0xffece1d0}};
    static int[] ids(Context context) {
        return AppWidgetManager.getInstance(context).getAppWidgetIds(new ComponentName(context, ScheduleWidgetProvider.class));
    }

    static void updateAll(Context context) {
        try {
            renderAll(context);
        } catch (RuntimeException exception) {
            Log.w("loolc-widget", "Unable to update home-screen widget", exception);
        }
    }

    @SuppressWarnings("deprecation")
    private static void renderAll(Context context) {
        int[] ids = ids(context);
        if (ids.length == 0) return;
        LocalDateTime now = LocalDateTime.now();
        WidgetScheduleStore store = new WidgetScheduleStore(context);
        WidgetScheduleStore.Day today = store.coursesFor(now.toLocalDate(), now);
        WidgetScheduleStore.Day tomorrow = store.coursesFor(now.toLocalDate().plusDays(1), now);
        scheduleBoundary(context, today, now);
        boolean dark = isDark(context);
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        for (int id : ids) {
            Bundle options = manager.getAppWidgetOptions(id);
            RemoteViews views;
            List<SizeF> sizes = WidgetSizing.exactSizes(options);
            if (Build.VERSION.SDK_INT >= 31 && !sizes.isEmpty()) {
                Map<SizeF, RemoteViews> variants = new LinkedHashMap<>();
                for (SizeF size : sizes) variants.put(size, sizedView(context, id, today, tomorrow, dark, size));
                views = new RemoteViews(variants);
            } else {
                RemoteViews portrait = sizedView(context, id, today, tomorrow, dark, WidgetSizing.portrait(options));
                RemoteViews landscape = sizedView(context, id, today, tomorrow, dark, WidgetSizing.landscape(options));
                views = new RemoteViews(landscape, portrait);
            }
            manager.updateAppWidget(id, views);
            if (Build.VERSION.SDK_INT < 31) {
                manager.notifyAppWidgetViewDataChanged(id, R.id.widget_today_courses);
                manager.notifyAppWidgetViewDataChanged(id, R.id.widget_tomorrow_courses);
            }
        }
    }

    private static RemoteViews sizedView(Context context, int id, WidgetScheduleStore.Day today,
                                         WidgetScheduleStore.Day tomorrow, boolean dark, SizeF size) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_schedule_content);
        int foreground = dark ? 0xffeeeeee : 0xff171717;
        views.setInt(R.id.widget_root, "setBackgroundColor", dark ? 0xff101010 : 0xfffdfdfd);
        views.setInt(R.id.widget_divider, "setBackgroundColor", dark ? 0xff333333 : 0xffe1e1e1);
        views.setOnClickPendingIntent(R.id.widget_root, openApp(context));
        views.setOnClickPendingIntent(R.id.widget_today_pane, open(context, today.date, 1));
        views.setOnClickPendingIntent(R.id.widget_tomorrow_pane, open(context, tomorrow.date, 2));
        views.setTextViewText(R.id.widget_today_title, "今天  " + today.date.format(DateTimeFormatter.ofPattern("M/d")));
        views.setTextViewText(R.id.widget_tomorrow_title, "明天  " + tomorrow.date.format(DateTimeFormatter.ofPattern("M/d")));
        views.setTextColor(R.id.widget_today_title, foreground);
        views.setTextColor(R.id.widget_tomorrow_title, foreground);
        views.setOnClickPendingIntent(R.id.widget_today_title, open(context, today.date, 1));
        views.setOnClickPendingIntent(R.id.widget_tomorrow_title, open(context, tomorrow.date, 2));
        int rowHeight = WidgetSizing.rowHeight(context, size);
        bindDay(context, views, id, today, 0, dark, rowHeight);
        bindDay(context, views, id, tomorrow, 1, dark, rowHeight);
        return views;
    }

    static boolean isDark(Context context) {
        return !"light".equals(context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("theme", "dark"));
    }

    @SuppressWarnings("deprecation")
    private static void bindDay(Context context, RemoteViews views, int widgetId, WidgetScheduleStore.Day day, int offset, boolean dark, int rowHeight) {
        int list = offset == 0 ? R.id.widget_today_courses : R.id.widget_tomorrow_courses;
        if (Build.VERSION.SDK_INT >= 31) {
            RemoteViews.RemoteCollectionItems.Builder items = new RemoteViews.RemoteCollectionItems.Builder()
                    .setHasStableIds(true).setViewTypeCount(COURSE_ROW_TYPES);
            for (int position = 0; position < dayRowCount(day); position++) {
                items.addItem(dayRowId(day, position), dayRow(context, day, position, dark, rowHeight));
            }
            views.setRemoteAdapter(list, items.build());
        } else {
            Intent service = new Intent(context, WidgetCoursesService.class)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId).putExtra("day_offset", offset)
                    .putExtra("row_height_px", rowHeight)
                    .setData(Uri.parse("loolc-widget://courses/" + widgetId + "/" + offset + "/" + rowHeight));
            views.setRemoteAdapter(list, service);
        }
        Intent activity = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setData(Uri.parse("loolc-widget://open/" + widgetId + "/" + offset));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        views.setPendingIntentTemplate(list, PendingIntent.getActivity(context, 20 + offset, activity, flags));
        SharedPreferences positions = context.getSharedPreferences("widget_position", Context.MODE_PRIVATE);
        String key = "head:" + widgetId + ":" + offset + ":" + rowHeight;
        String head = day.date + ":" + (day.all.isEmpty() ? "empty" : day.all.get(0).optString("id"));
        if (!head.equals(positions.getString(key, ""))) {
            views.setScrollPosition(list, 0);
            positions.edit().putString(key, head).apply();
        }
    }

    static int dayRowCount(WidgetScheduleStore.Day day) {
        int courseCount = day.all.size();
        return courseCount == 0 ? 1 : Math.max(2, courseCount);
    }

    static long dayRowId(WidgetScheduleStore.Day day, int position) {
        if (position >= day.all.size()) return 0;
        long value = 0xcbf29ce484222325L;
        String id = day.all.get(position).optString("id");
        for (int i = 0; i < id.length(); i++) value = (value ^ id.charAt(i)) * 0x100000001b3L;
        return value;
    }

    static RemoteViews dayRow(Context context, WidgetScheduleStore.Day day, int position, boolean dark, int rowHeight) {
        RemoteViews row = position < day.all.size()
                ? courseRow(context, day.all.get(position), day, dark, rowHeight)
                : placeholderRow(context, day, dark, rowHeight);
        row.setOnClickFillInIntent(R.id.widget_course, new Intent().putExtra("widget_date", day.date.toString()));
        return row;
    }

    private static RemoteViews placeholderRow(Context context, WidgetScheduleStore.Day day, boolean dark, int rowHeight) {
        RemoteViews row = new RemoteViews(context.getPackageName(), R.layout.widget_course_placeholder);
        int height = rowHeight;
        String message = "";
        if (day.all.isEmpty()) {
            height = rowHeight * 2 + context.getResources().getDimensionPixelSize(R.dimen.widget_course_gap);
            message = !day.loggedIn ? "点击登录" : !day.complete ? "点击同步课表"
                    : day.finished ? "今天的课已结束" : "没有课程";
        }
        row.setImageViewBitmap(R.id.widget_course_height, WidgetSizing.heightGuide(context, height));
        row.setTextViewText(R.id.widget_placeholder_message, message);
        row.setTextColor(R.id.widget_placeholder_message, dark ? 0xffa3a3a3 : 0xff666666);
        row.setContentDescription(R.id.widget_course, message.isEmpty() ? "打开课表" : message + "，打开课表");
        return row;
    }

    private static RemoteViews courseRow(Context context, JSONObject course, WidgetScheduleStore.Day day, boolean dark, int rowHeight) {
        RemoteViews row = new RemoteViews(context.getPackageName(), R.layout.widget_course);
        row.setImageViewBitmap(R.id.widget_course_height, WidgetSizing.heightGuide(context, rowHeight));
        String name = course.optString("name");
        int index = course.optInt("colorIndex", -1);
        if (index < 0 || index >= LIGHT.length) index = (int) (Integer.toUnsignedLong(name.hashCode()) % LIGHT.length);
        int[] palette = (dark ? DARK : LIGHT)[index];
        boolean conflict = day.conflict(course);
        int background = conflict ? (dark ? 0xff2b1a1a : 0xfffff5f4) : palette[0];
        int ink = conflict ? (dark ? 0xffefb1a9 : 0xffa1453c) : palette[1];
        int secondary = dark ? 0xffa3a3a3 : 0xff666666;
        row.setInt(R.id.widget_course, "setBackgroundColor", background);
        row.setTextViewText(R.id.widget_course_name, name);
        row.setTextViewText(R.id.widget_course_room, rooms(course));
        row.setTextViewText(R.id.widget_course_time, ScheduleClock.label(course));
        row.setTextColor(R.id.widget_course_name, ink);
        row.setTextColor(R.id.widget_course_room, conflict ? ink : secondary);
        row.setTextColor(R.id.widget_course_time, ScheduleClock.mismatch(course) ? (dark ? 0xffdfb477 : 0xffa5732f) : conflict ? ink : secondary);
        row.setContentDescription(R.id.widget_course, name + "，" + rooms(course) + "，" + ScheduleClock.label(course)
                + (conflict ? "，时间冲突" : ""));
        return row;
    }

    private static String rooms(JSONObject course) {
        JSONArray values = course.optJSONArray("rooms");
        List<String> rooms = new ArrayList<>();
        if (values != null) for (int i = 0; i < values.length(); i++) {
            if (!values.optString(i).isEmpty()) rooms.add(values.optString(i));
        }
        return rooms.isEmpty() ? "教室待定" : String.join(" / ", rooms);
    }

    private static PendingIntent openApp(Context context) {
        Intent intent = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 8, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent open(Context context, LocalDate date, int requestCode) {
        Intent intent = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("widget_date", date.toString());
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent boundaryIntent(Context context) {
        return PendingIntent.getBroadcast(context, 4, new Intent(context, ScheduleWidgetProvider.class).setAction(BOUNDARY),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void scheduleBoundary(Context context, WidgetScheduleStore.Day today, LocalDateTime now) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (!today.loggedIn) {
            WidgetRefreshJob.cancelBoundary(context);
            if (alarms != null) alarms.cancel(boundaryIntent(context));
            return;
        }
        ZoneId zone = ZoneId.systemDefault();
        long nowMillis = now.atZone(zone).toInstant().toEpochMilli();
        long next = now.toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 1000;
        for (JSONObject course : today.all) {
            int[] range = ScheduleClock.range(course);
            if (range == null) continue;
            int end = range[1];
            long boundary = today.date.atTime(end / 60, end % 60).atZone(zone).toInstant().toEpochMilli() + 1000;
            if (boundary > nowMillis) next = Math.min(next, boundary);
        }
        WidgetRefreshJob.scheduleBoundary(context, next);
        if (alarms != null) scheduleBoundaryAlarm(alarms, next, boundaryIntent(context));
    }

    private static void scheduleBoundaryAlarm(AlarmManager alarms, long next, PendingIntent operation) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, operation);
                return;
            }
        } catch (RuntimeException exception) {
            Log.w("loolc-widget", "Unable to schedule exact widget refresh", exception);
        }
        try { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, operation); }
        catch (RuntimeException exception) { Log.w("loolc-widget", "Unable to schedule widget boundary alarm", exception); }
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        updateAll(context);
        WidgetRefreshJob.enqueue(context);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        updateAll(context);
    }

    @Override public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent.getAction();
        if (AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED.equals(action)) {
            updateAll(context);
            return;
        }
        if (BOUNDARY.equals(action) || Intent.ACTION_DATE_CHANGED.equals(action)
                || Intent.ACTION_TIME_CHANGED.equals(action) || Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                || Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            updateAll(context);
            WidgetRefreshJob.enqueue(context);
        }
    }

    @Override public void onDisabled(Context context) {
        WidgetRefreshJob.cancel(context);
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms != null) alarms.cancel(boundaryIntent(context));
    }
}
