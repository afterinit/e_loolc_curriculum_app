package com.loolc.class_app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** 保存当前账号的学期信息和已读取课表，供离线查看。 */
final class ScheduleStore {
    private final SharedPreferences preferences;

    ScheduleStore(Context context) {
        preferences = context.getSharedPreferences("school_schedule", Context.MODE_PRIVATE);
    }

    void useAccount(String account) {
        if (!account.equals(preferences.getString("account", ""))) {
            preferences.edit().clear().putString("account", account).commit();
        }
    }

    JSONObject read(String key) {
        try {
            String value = preferences.getString(key, null);
            return value == null ? null : new JSONObject(value);
        } catch (Exception exception) {
            return null;
        }
    }

    void write(String key, JSONObject value) {
        SharedPreferences.Editor edit = preferences.edit().putString(key, value.toString());
        if (key.startsWith("raw:")) edit.putLong("revision", Math.max(System.currentTimeMillis(), revision() + 1));
        edit.apply();
    }

    long revision() {
        return preferences.getLong("revision", 0);
    }

    void clear() {
        preferences.edit().clear().commit();
    }
}
