package com.lyrnox.heatup;

import android.content.Context;

/** Restores orphaned root profile state after crashes or process death. */
public final class RecoveryManager {
    private RecoveryManager() {
    }

    public static RootController.Result recoverBlocking(Context context) {
        Context app = context.getApplicationContext();
        if (!RootStateManager.isActive(app)) {
            return new RootController.Result(true, true, "无遗留状态", "");
        }
        return new PerformanceController(app).recoverIfNeeded();
    }

    public static void recoverAsync(Context context) {
        final Context app = context.getApplicationContext();
        if (!RootStateManager.isActive(app)) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    recoverBlocking(app);
                } catch (Throwable ignored) {
                }
            }
        }, "HeatRootRecover");
        t.setDaemon(true);
        t.start();
    }
}
