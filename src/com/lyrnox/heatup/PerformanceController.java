package com.lyrnox.heatup;

import android.content.Context;

/** High-level coordinator for safe root performance profiles. */
public final class PerformanceController {
    private final Context context;
    private final RootController root;
    private volatile boolean active;
    private volatile RootController.Result lastResult;

    public PerformanceController(Context context) {
        this.context = context.getApplicationContext();
        this.root = new RootController(this.context);
        this.lastResult = new RootController.Result(true, true, "未启用", "");
    }

    public synchronized RootController.Result apply(int appPid) {
        if (active && RootStateManager.isActive(context)) {
            return lastResult;
        }
        RootController.Result r = root.apply(appPid);
        lastResult = r;
        active = r.success && r.stateFile.length() > 0;
        return r;
    }

    public synchronized RootController.Result restore() {
        if (!active && !RootStateManager.needsRecovery(context)) {
            lastResult = new RootController.Result(true, true, "未启用", "");
            return lastResult;
        }
        RootController.Result r = root.restore();
        lastResult = r;
        // Keep active=true on failure so a later retry still attempts recovery.
        active = !r.success;
        return r;
    }

    public synchronized RootController.Result recoverIfNeeded() {
        if (!RootStateManager.needsRecovery(context)) {
            return new RootController.Result(true, true, "无遗留状态", "");
        }
        RootController.Result r = root.recover();
        lastResult = r;
        active = !r.success;
        return r;
    }

    public boolean isActive() {
        return active;
    }

    public RootController.Result getLastResult() {
        return lastResult;
    }
}
