package com.phoneprint.app.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.phoneprint.app.core.PrintSettings;

import org.json.JSONObject;

/** 应用级默认参数。 */
public final class Prefs {

    private static final String PREF = "phoneprint_settings";
    private static final String KEY_DEFAULTS = "defaults";
    private static final String KEY_AUTO_SCAN = "autoScan";

    private Prefs() {
    }

    private static SharedPreferences sp(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static PrintSettings defaults(Context context) {
        String raw = sp(context).getString(KEY_DEFAULTS, "");
        if (raw == null || raw.isEmpty()) return new PrintSettings();
        try {
            return PrintSettings.fromJson(new JSONObject(raw));
        } catch (Exception e) {
            return new PrintSettings();
        }
    }

    public static void saveDefaults(Context context, PrintSettings settings) {
        sp(context).edit().putString(KEY_DEFAULTS, settings.toJson().toString()).apply();
    }

    public static boolean autoScan(Context context) {
        return sp(context).getBoolean(KEY_AUTO_SCAN, true);
    }

    public static void setAutoScan(Context context, boolean value) {
        sp(context).edit().putBoolean(KEY_AUTO_SCAN, value).apply();
    }
}
