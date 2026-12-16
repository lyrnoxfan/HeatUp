package com.lyrnox.heatup;

import android.content.Context;
import android.content.SharedPreferences;

/** Persists whether a root profile state file is believed to be active. */
public final class RootStateManager {
    private static final String PREFS = "root_state";
    private static final String KEY_ACTIVE = "active";
    private static final String KEY_STATE_FILE = "state_file";

    private RootStateManager() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isActive(Context context) {
        return prefs(context).getBoolean(KEY_ACTIVE, false);
    }

    public static String getStateFile(Context context) {
        return prefs(context).getString(KEY_STATE_FILE, "");
    }

    public static void markApplied(Context context, String stateFile) {
        prefs(context).edit()
                .putBoolean(KEY_ACTIVE, true)
                .putString(KEY_STATE_FILE, stateFile == null ? "" : stateFile)
                .apply();
    }

    public static void clear(Context context) {
        prefs(context).edit().putBoolean(KEY_ACTIVE, false).putString(KEY_STATE_FILE, "").apply();
    }
}
