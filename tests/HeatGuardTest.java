package com.lyrnox.heatup;

public final class HeatGuardTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static HeatConfig config(int minutes, float limit) {
        return new HeatConfig(HeatConfig.MODE_FAST, false, false, false, false, false, minutes, limit);
    }

    public static void main(String[] args) {
        HeatConfig cfg = config(5, 45f);
        HeatConfig off = config(0, 0f);
        HeatGuard guard = new HeatGuard();
        check(config(5, Float.NaN).tempLimit == 45f, "invalid limit does not disable protection");
        check(guard.stopReason(cfg, 0, 45, 0, true) != null, "preflight at threshold");
        check(guard.stopReason(cfg, 0, Float.NaN, -1, true) != null, "missing at start");
        check(guard.stopReason(cfg, 0, 44.9f, -1, true) == null, "older Android without system status");
        check(guard.stopReason(cfg, 0, 45, 2, false) == null, "first hot");
        check(guard.stopReason(cfg, 1, 42, 0, false) == null, "cold resets consecutive samples");
        for (int i = 1; i <= 3; i++) {
            check((guard.stopReason(cfg, i, 46, 0, false) != null) == (i == 3), "hot streak " + i);
        }
        check(guard.stopReason(config(5, 46f), 10, 47, 0, false) == null, "changed limit resets count");
        for (int i = 1; i <= 3; i++) {
            check((guard.stopReason(cfg, i, Float.NaN, 0, false) != null) == (i == 3), "missing streak " + i);
        }
        check(guard.stopReason(cfg, 299999, 30, 0, false) == null, "within duration");
        check(guard.stopReason(cfg, 300000, 30, 0, false) != null, "duration inclusive");
        check(guard.stopReason(off, Long.MAX_VALUE, Float.NaN, 0, false) == null, "explicit limits off");
        check(guard.stopReason(off, 0, 30, 3, false) != null, "system severe still stops immediately");
        HeatConfig empty = new HeatConfig(HeatConfig.MODE_GENTLE, false, true, false, false,
                false, false, false, 100, true, 5, 45f);
        check(guard.stopReason(empty, 0, 30, 0, true) != null, "no effective load");

        final int[] calls = {0};
        HeatState.Listener listener = s -> calls[0]++;
        HeatState.addListener(listener);
        HeatState.addListener(listener);
        HeatState.setStarting(cfg);
        check(HeatState.current.running && HeatState.current.starting, "can stop during startup");
        HeatState.Snapshot run = new HeatState.Snapshot();
        run.running = true;
        run.gpuActive = true;
        run.gpuTemp = 51f;
        run.elapsedMs = 2300;
        run.networkBytes = 1234;
        HeatState.update(run);
        HeatState.setReconfiguring(off);
        check(HeatState.current.starting && HeatState.current.networkBytes == 1234, "configuration pause");
        HeatState.setStopping();
        check(HeatState.current.running && HeatState.current.stopping, "busy until cleanup ends");
        HeatState.setStopped("test", 1235);
        HeatState.Snapshot stopped = HeatState.current;
        check(!stopped.running && !stopped.stopping && !stopped.gpuActive, "stopped");
        check(stopped.gpuTemp == 51f && stopped.networkBytes == 1235 && stopped.elapsedMs == 2300, "final readings");
        HeatState.removeListener(listener);
        HeatState.setStarting(off);
        check(calls[0] == 5 && HeatState.lastStopReason.isEmpty() && HeatState.current.elapsedMs == 0,
                "listener registration and fresh session");
        System.out.println("Heat guard and state transitions OK");
    }
}
