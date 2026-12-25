package com.lyrnox.heatup;

import android.content.Context;
import android.util.Log;

/** Restores orphaned root profile state after crashes, process death or reboot. */
public final class RecoveryManager {
    private RecoveryManager() {
    }

    static synchronized void recoverIfIdle(Context context) {
        if (!HeatState.current.running) recoverBlocking(context);
    }

    public static synchronized RootController.Result recoverBlocking(Context context) {
        Context app = context.getApplicationContext();
        if (!RootStateManager.needsRecovery(app)) {
            return new RootController.Result(true, true, "无遗留状态", "");
        }
        RootController.Result r = new PerformanceController(app).recoverIfNeeded();
        if (!r.success) {
            Log.w("HeatUpRoot", "recovery pending: " + r.message);
        }
        return r;
    }

    public static void recoverAsync(Context context) {
        final Context app = context.getApplicationContext();
        if (!RootStateManager.needsRecovery(app)) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    recoverIfIdle(app);
                } catch (Throwable t) {
                    Log.w("HeatUpRoot", "recoverAsync failed: " + t.getClass().getSimpleName());
                }
            }
        }, "HeatRootRecover");
        t.setDaemon(true);
        t.start();
    }
}
