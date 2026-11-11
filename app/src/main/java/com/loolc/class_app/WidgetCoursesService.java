package com.loolc.class_app;

import android.content.Context;
import android.content.Intent;
import android.appwidget.AppWidgetManager;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import java.time.LocalDateTime;

/** 为旧版 Android 的小组件提供按天滚动的课程列表。 */
public final class WidgetCoursesService extends RemoteViewsService {
    @Override public RemoteViewsFactory onGetViewFactory(Intent intent) {
        int offset = intent.getIntExtra("day_offset", 0) == 1 ? 1 : 0;
        int height = intent.getIntExtra("row_height_px", 0);
        if (height <= 0) height = WidgetSizing.defaultRowHeight(this,
                intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID));
        return new CoursesFactory(getApplicationContext(), offset, height);
    }

    private static final class CoursesFactory implements RemoteViewsFactory {
        private final Context context;
        private final int offset;
        private final int rowHeight;
        private WidgetScheduleStore.Day day;

        CoursesFactory(Context context, int offset, int rowHeight) {
            this.context = context;
            this.offset = offset;
            this.rowHeight = rowHeight;
        }

        @Override public synchronized void onCreate() { onDataSetChanged(); }
        @Override public synchronized void onDataSetChanged() {
            LocalDateTime now = LocalDateTime.now();
            day = new WidgetScheduleStore(context).coursesFor(now.toLocalDate().plusDays(offset), now);
        }
        @Override public synchronized void onDestroy() { day = null; }
        @Override public synchronized int getCount() { return day == null ? 0 : ScheduleWidgetProvider.dayRowCount(day); }
        @Override public synchronized RemoteViews getViewAt(int position) {
            if (day == null || position < 0 || position >= ScheduleWidgetProvider.dayRowCount(day)) return null;
            return ScheduleWidgetProvider.dayRow(context, day, position, ScheduleWidgetProvider.isDark(context), rowHeight);
        }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return ScheduleWidgetProvider.COURSE_ROW_TYPES; }
        @Override public synchronized long getItemId(int position) {
            return day == null || position < 0 || position >= ScheduleWidgetProvider.dayRowCount(day)
                    ? 0 : ScheduleWidgetProvider.dayRowId(day, position);
        }
        @Override public boolean hasStableIds() { return true; }
    }
}
