package com.lyrnox.heatup;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Durable bookkeeping for root profile state. All mutations use commit() so a
 * process kill immediately after an operation cannot lose the recovery marker.
 */
public final class RootStateManager {
    private static final String PREFS = "root_state";
    private static final String KEY_ACTIVE = "active";
    private static final String KEY_PENDING = "pending";
    private static final String KEY_STATE_FILE = "state_file";
    private static final String KEY_LAST_ERROR = "last_error";
    private static final String KEY_LAST_OPERATION = "last_operation";
    private static final String KEY_LAST_UPDATE = "last_update_ms";

    private RootStateManager() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isActive(Context context) {
        return prefs(context).getBoolean(KEY_ACTIVE, false);
    }

    public static boolean isPending(Context context) {
        return prefs(context).getBoolean(KEY_PENDING, false);
    }

    /** True when a profile may still be applied or a previous operation failed. */
    public static boolean needsRecovery(Context context) {
        return isActive(context) || isPending(context);
    }

    public static String getStateFile(Context context) {
        return prefs(context).getString(KEY_STATE_FILE, "");
    }

    public static String getLastError(Context context) {
        return prefs(context).getString(KEY_LAST_ERROR, "");
    }

    public static String getLastOperation(Context context) {
        return prefs(context).getString(KEY_LAST_OPERATION, "");
    }

    /** Written before invoking the root apply command. */
    public static void markApplyStarted(Context context) {
        prefs(context).edit()
                .putBoolean(KEY_PENDING, true)
                .putBoolean(KEY_ACTIVE, false)
                .putString(KEY_LAST_ERROR, "")
                .putString(KEY_LAST_OPERATION, "apply_started")
                .putLong(KEY_LAST_UPDATE, System.currentTimeMillis())
                .commit();
    }

    public static void markApplied(Context context, String stateFile) {
        prefs(context).edit()
                .putBoolean(KEY_PENDING, true)
                .putBoolean(KEY_ACTIVE, true)
                .putString(KEY_STATE_FILE, stateFile == null ? "" : stateFile)
                .putString(KEY_LAST_ERROR, "")
                .putString(KEY_LAST_OPERATION, "applied")
                .putLong(KEY_LAST_UPDATE, System.currentTimeMillis())
                .commit();
    }

    public static void markOperationError(Context context, String operation, String error) {
        prefs(context).edit()
                .putBoolean(KEY_PENDING, true)
                .putString(KEY_LAST_ERROR, error == null ? "" : error)
                .putString(KEY_LAST_OPERATION, operation == null ? "error" : operation)
                .putLong(KEY_LAST_UPDATE, System.currentTimeMillis())
                .commit();
    }

    /** Records an error without creating a recovery marker (no state was changed). */
    public static void recordError(Context context, String operation, String error) {
        prefs(context).edit()
                .putString(KEY_LAST_ERROR, error == null ? "" : error)
                .putString(KEY_LAST_OPERATION, operation == null ? "error" : operation)
                .putLong(KEY_LAST_UPDATE, System.currentTimeMillis())
                .commit();
    }

    public static void clear(Context context) {
        prefs(context).edit()
                .putBoolean(KEY_ACTIVE, false)
                .putBoolean(KEY_PENDING, false)
                .putString(KEY_STATE_FILE, "")
                .putString(KEY_LAST_ERROR, "")
                .putString(KEY_LAST_OPERATION, "cleared")
                .putLong(KEY_LAST_UPDATE, System.currentTimeMillis())
                .commit();
    }
}
