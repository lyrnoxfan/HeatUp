package com.lyrnox.heatup;

import java.util.Collections;
import java.util.Map;

public final class MonitorTest {
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        MonitorHistory history = new MonitorHistory();
        long hour = 3_600_000_000_000L;
        check(history.intervalMs(0) == 0, "first interval");
        check(history.intervalMs(1_000_000_000L) == 1000, "sampling interval");
        check(Double.isNaN(history.accumulate(Float.NaN, 0)), "missing first power");
        check(history.accumulate(-2, 0) == 0, "first power");
        check(history.accumulate(-4, hour) == -3, "signed trapezoid");
        Map<Integer, long[]> cpu = Collections.singletonMap(-1, new long[]{100, 50});
        check(history.replaceCpu(cpu).isEmpty(), "first cpu");
        check(history.replaceCpu(cpu) == cpu, "previous cpu");

        history.breakContinuity();
        check(history.intervalMs(10 * hour) == 0, "pause resets interval");
        check(history.replaceCpu(cpu).isEmpty(), "pause resets cpu");
        check(history.accumulate(2, 10 * hour) == -3, "no energy during pause");
        check(history.accumulate(2, 11 * hour) == -1, "accumulation resumes");
        check(history.accumulate(Float.NaN, 12 * hour) == -1, "missing power");
        check(history.accumulate(2, 13 * hour) == -1, "no interpolation over missing data");

        long[] previous = {100, 50};
        check(MonitorHistory.utilization(new long[]{200, 75}, previous) == 75f, "normal cpu");
        check(Float.isNaN(MonitorHistory.utilization(previous, previous)), "stalled cpu");
        check(Float.isNaN(MonitorHistory.utilization(new long[]{200, 49}, previous)), "idle rollback");
        check(Float.isNaN(MonitorHistory.utilization(new long[]{101, 58}, previous)), "busy rollback");
        System.out.println("Monitor continuity and CPU deltas OK");
    }
}
