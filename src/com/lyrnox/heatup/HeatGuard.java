package com.lyrnox.heatup;

import java.util.Locale;

/** One instance per run. The caller supplies elapsed (monotonic) time. */
final class HeatGuard {
    private static final int SEVERE = 3; // PowerManager.THERMAL_STATUS_SEVERE (API 29)
    private static final int CONFIRM_SAMPLES = 3;
    private int hot;
    private int missing;
    private float lastLimit;

    String stopReason(HeatConfig cfg, long elapsedMs, float battery, int status, boolean preflight) {
        if (!cfg.hasLoad()) return "未启用有效负载，请选择至少一个模块";
        if (status >= SEVERE) return "系统热状态达到严重或更高，已停止保护";
        if (cfg.durationMin > 0 && elapsedMs >= cfg.durationMin * 60000L) {
            return "已达到最长运行时间 " + cfg.durationMin + " 分钟";
        }
        if (lastLimit != cfg.tempLimit || preflight) {
            lastLimit = cfg.tempLimit;
            hot = missing = 0;
        }
        if (cfg.tempLimit == 0f) return null;
        boolean valid = Float.isFinite(battery);
        missing = valid ? 0 : missing + 1;
        hot = valid && battery >= cfg.tempLimit ? hot + 1 : 0;
        int required = preflight ? 1 : CONFIRM_SAMPLES;
        if (missing >= required) return "读不到电池温度，温度保护不可用";
        if (hot >= required) {
            return String.format(Locale.US, "电池温度 %.1f°C 已达到保护阈值 %.1f°C", battery, cfg.tempLimit);
        }
        return null;
    }
}
