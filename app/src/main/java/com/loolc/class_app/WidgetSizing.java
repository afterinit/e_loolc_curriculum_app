package com.loolc.class_app;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.util.LruCache;
import android.util.SizeF;

import java.util.ArrayList;
import java.util.List;

/** 按桌面提供的组件尺寸，为每栏分配两个完整课程位置。 */
final class WidgetSizing {
    private static final LruCache<String, Bitmap> GUIDES = new LruCache<>(8);

    @SuppressWarnings("deprecation")
    static List<SizeF> exactSizes(Bundle options) {
        List<SizeF> result = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            Object value = options.get(AppWidgetManager.OPTION_APPWIDGET_SIZES);
            if (value instanceof ArrayList<?>) for (Object item : (ArrayList<?>) value) {
                if (item instanceof SizeF) {
                    SizeF size = (SizeF) item;
                    if (size.getWidth() > 0 && size.getHeight() > 40 && !result.contains(size)) result.add(size);
                    if (result.size() == 16) break;
                }
            }
        }
        return result;
    }

    static SizeF portrait(Bundle options) {
        return new SizeF(positive(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), 250),
                positive(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                        positive(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT), 110)));
    }

    static SizeF landscape(Bundle options) {
        return new SizeF(positive(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH), 250),
                positive(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT), 110));
    }

    static int rowHeight(Context context, SizeF size) {
        float density = context.getResources().getDisplayMetrics().density;
        int padding = context.getResources().getDimensionPixelSize(R.dimen.widget_outer_padding);
        int title = context.getResources().getDimensionPixelSize(R.dimen.widget_day_header_height);
        int divider = context.getResources().getDimensionPixelSize(R.dimen.widget_course_gap);
        int body = (int) Math.floor(size.getHeight() * density) - padding * 2 - title;
        return Math.max(1, (body - divider) / 2);
    }

    static int defaultRowHeight(Context context, int widgetId) {
        Bundle options = AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId);
        boolean landscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return rowHeight(context, landscape ? landscape(options) : portrait(options));
    }

    static synchronized Bitmap heightGuide(Context context, int pixels) {
        int density = context.getResources().getDisplayMetrics().densityDpi;
        String key = density + ":" + pixels;
        Bitmap result = GUIDES.get(key);
        if (result == null) {
            result = Bitmap.createBitmap(1, pixels, Bitmap.Config.ARGB_8888);
            result.setDensity(density);
            GUIDES.put(key, result);
        }
        return result;
    }

    private static int positive(int value, int fallback) { return value > 0 ? value : fallback; }
}
