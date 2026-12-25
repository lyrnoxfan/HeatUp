package com.lyrnox.heatup;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JVM unit/concurrency tests for Android-free core classes.
 */
public final class HeatUpCoreTest {
    private static int passed = 0;

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        passed++;
    }

    private static void checkNear(double actual, double expected, double tolerance, String message) {
        if (Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(message + " actual=" + actual + " expected=" + expected);
        }
        passed++;
    }

    public static void main(String[] args) throws Exception {
        testTrafficBudgetConcurrency();
        testTrafficBudgetUnlimited();
        testThermalClassifier();
        testLoadSettings();
        testCpuBurnerLifecycle();
        testNetworkCap();
        testNetworkRateLimitAndCancel();
        testCpuRapidRestartNoThreadLeak();
        testNetworkRapidRestartNoThreadLeak();
        testBenchmarkStats();
        testBenchmarkResultAndExport();
        System.out.println("ALL CORE TESTS PASSED (" + passed + " checks)");
    }

    private static void testTrafficBudgetConcurrency() throws Exception {
        final long limit = 1_000_003L;
        final TrafficBudget budget = new TrafficBudget(limit);
        final AtomicBoolean exhausted = new AtomicBoolean(false);
        Thread[] threads = new Thread[8];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (true) {
                        int want = budget.reserve(8192);
                        if (want == 0) {
                            exhausted.set(true);
                            return;
                        }
                        budget.commit(want, 0);
                    }
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) t.join(5000);
        check(exhausted.get(), "budget should be exhausted");
        check(budget.getCommitted() == limit, "committed must equal limit exactly, got " + budget.getCommitted());
        check(budget.reserve(1) == 0, "no reservation after exhaustion");
        // Return unused reservation
        TrafficBudget b2 = new TrafficBudget(100);
        int r = b2.reserve(60);
        check(r == 60, "reserve 60");
        b2.commit(20, 40);
        check(b2.getCommitted() == 20, "commit actual 20");
        check(b2.reserve(80) == 80, "reservation returned");
        b2.releaseReservation(80);
        check(b2.getReserved() == 20, "unused reservation released, active reservation kept");
    }

    private static void testTrafficBudgetUnlimited() {
        TrafficBudget budget = new TrafficBudget(TrafficBudget.UNLIMITED);
        check(budget.isUnlimited(), "budget unlimited flag");
        check(budget.getLimit() == TrafficBudget.UNLIMITED, "budget unlimited limit");
        check(budget.reserve(8192) == 8192, "unlimited reserve returns want");
        budget.commit(8192, 0);
        check(budget.reserve(65536) == 65536, "unlimited reserve again");
        budget.commit(100, 65436);
        check(budget.getCommitted() == 8292L, "unlimited committed sum");
        check(budget.getReserved() == 0L, "unlimited reserved stays zero");
        budget.releaseReservation(100);
        check(budget.getReserved() == 0L, "unlimited release ignored safely");
        check(!budget.isExhausted(), "unlimited never exhausted");
        check(budget.reserve(0) == 0, "unlimited reserve zero");
    }

    private static void testThermalClassifier() {
        check("CPU".equals(ThermalClassifier.classify("cpullc-0-0")), "cpullc is CPU");
        check("CPU".equals(ThermalClassifier.classify("cpu-0-2-1")), "cpu is CPU");
        check("GPU".equals(ThermalClassifier.classify("gpuss-0")), "gpuss is GPU");
        check("Ignored".equals(ThermalClassifier.classify("cpu-hw-trip-0")), "trip ignored");
        check("Ignored".equals(ThermalClassifier.classify("pm8550-bcl-lvl0")), "bcl ignored");
        check("Ignored".equals(ThermalClassifier.classify("vbat")), "vbat ignored");
        check("Skin".equals(ThermalClassifier.classify("shell_front")), "shell is Skin");
        check("Skin".equals(ThermalClassifier.classify("sys-therm-0")), "sys-therm is Skin");
        check("PMIC".equals(ThermalClassifier.classify("pm8550_tz")), "pm8550 is PMIC");
        check("Unknown".equals(ThermalClassifier.classify("qmx-0-0")), "qmx unknown, not CPU");
        check("SoC".equals(ThermalClassifier.classify("tsens-0")), "tsens is SoC");
        check("Battery".equals(ThermalClassifier.classify("battery")), "battery category");

        checkNear(ThermalClassifier.normalizeThermalC(45000f), 45.0, 1e-4, "mC");
        checkNear(ThermalClassifier.normalizeThermalC(450f), 45.0, 1e-4, "0.1C");
        checkNear(ThermalClassifier.normalizeThermalC(45f), 45.0, 1e-4, "C");
        check(Float.isNaN(ThermalClassifier.normalizeThermalC(-40960f)), "sentinel negative invalid");
        check(Float.isNaN(ThermalClassifier.normalizeThermalC(0f)), "zero invalid");
        checkNear(ThermalClassifier.normalizeBatteryTenthsC(350f), 35.0, 1e-4, "battery tenths");
        checkNear(ThermalClassifier.normalizeBatterySysfsC(35000f), 35.0, 1e-4, "battery mC");
        checkNear(ThermalClassifier.normalizeBatterySysfsC(350f), 35.0, 1e-4, "battery tenths sysfs");

        check("mA".equals(ThermalClassifier.currentUnit(784f)), "784 inferred mA");
        checkNear(ThermalClassifier.normalizeCurrentA(784f), 0.784, 1e-4, "mA to A");
        check("uA".equals(ThermalClassifier.currentUnit(500000f)), "500000 inferred uA");
        checkNear(ThermalClassifier.normalizeCurrentA(500000f), 0.5, 1e-4, "uA to A");
        checkNear(ThermalClassifier.normalizeCurrentA(-1428f), -1.428, 1e-4, "negative current sign kept");
        check("GPU".equals(ThermalClassifier.classify("gpu_cpu_sensor")), "GPU checked before CPU");
        check("Battery".equals(ThermalClassifier.classify("battery_temp")), "battery temp category");
        check("Ignored".equals(ThermalClassifier.classify("cpu_hw_trip_0")), "trip ignored");
        check("PMIC".equals(ThermalClassifier.classify("pm8550b")), "pmic category");
        check(Float.isNaN(ThermalClassifier.normalizeThermalC(Float.NaN)), "NaN thermal invalid");
        check(Float.isNaN(ThermalClassifier.normalizeThermalC(Float.POSITIVE_INFINITY)), "inf thermal invalid");
        checkNear(ThermalClassifier.normalizeThermalC(99999f), 99.999, 1e-3, "large mC thermal normalized");
        check(Float.isNaN(ThermalClassifier.normalizeBatterySysfsC(0f)), "battery zero invalid");
        checkNear(ThermalClassifier.normalizeBatterySysfsC(35000f), 35.0, 1e-4, "battery sysfs mC");
        check("uA".equals(ThermalClassifier.currentUnit(12000f)), "12000 uA");
    }

    private static void testLoadSettings() {
        int cores = 8;
        HeatConfig fast = new HeatConfig(HeatConfig.MODE_FAST, false, true, true, false, false, 10, 45f);
        check(fast.cpuEnabled, "old constructor enables CPU");
        check(fast.gpuEnabled, "fast enables GPU");
        check(fast.intensityPercent == 100, "default intensity 100");
        LoadSettings fs = LoadSettings.from(fast, cores);
        check(fs.cpuThreads == 8, "fast threads = cores");
        check(fs.cpuDutyPercent == 85, "fast duty 85");
        check(fs.gpuSize == 64 && fs.gpuLoops == 96, "fast gpu params");
        check(fs.networkThreads == 2, "fast net threads");
        check(fs.networkMaxBytes == NetworkBurner.MAX_BYTES, "default network cap");
        check(fs.networkMaxBytes == NetworkBurner.UNLIMITED_BYTES, "default network is unlimited");
        check(NetworkBurner.MAX_BYTES == NetworkBurner.UNLIMITED_BYTES, "MAX_BYTES alias is unlimited");

        HeatConfig gentle = new HeatConfig(HeatConfig.MODE_GENTLE, true, false, true, false, false, 10, 45f);
        LoadSettings gs = LoadSettings.from(gentle, cores);
        check(gs.cpuThreads == 4, "gentle threads = cores/2");
        check(gs.cpuDutyPercent == 50, "gentle duty 50");
        check(gs.gpuSize == 0 && gs.gpuLoops == 0, "gentle no GPU");

        HeatConfig extreme = new HeatConfig(HeatConfig.MODE_EXTREME, true, true, false, false, false,
                false, false, 100, false, 10, 45f);
        LoadSettings es = LoadSettings.from(extreme, cores);
        check(es.cpuThreads == 16, "extreme threads = cores*2");
        check(es.cpuDutyPercent == 100, "extreme duty 100");
        check(es.gpuSize == 128 && es.gpuLoops == 256, "extreme gpu params");
        check(es.networkThreads == 3, "extreme net threads");

        HeatConfig half = new HeatConfig(HeatConfig.MODE_FAST, true, true, false, false, false,
                false, false, 50, false, 10, 45f);
        LoadSettings hs = LoadSettings.from(half, cores);
        check(hs.cpuDutyPercent == 42, "50% intensity scales duty, got " + hs.cpuDutyPercent);
        check(hs.gpuLoops == 48, "50% intensity scales loops, got " + hs.gpuLoops);
    }

    private static void testCpuBurnerLifecycle() throws Exception {
        CpuBurner burner = new CpuBurner();
        LoadSettings settings = new LoadSettings(2, 20, 0, 0, 0, 1, 0, 1);
        burner.configure(settings);
        for (int round = 0; round < 5; round++) {
            burner.start();
            check(burner.isRunning(), "cpu should run round " + round);
            Thread.sleep(350L);
            long beforeStop = burner.getWorkUnits();
            long t0 = System.currentTimeMillis();
            burner.stop();
            long stopMs = System.currentTimeMillis() - t0;
            check(stopMs < 1200, "cpu stop responsive, took " + stopMs + "ms");
            check(beforeStop > 0L, "cpu should produce work units");
            long afterStop = burner.getWorkUnits();
            Thread.sleep(150L);
            check(burner.getWorkUnits() == afterStop, "cpu work units stop increasing after stop");
            check(!burner.isRunning(), "cpu stopped");
        }
    }

    private static java.util.concurrent.ExecutorService newDaemonExecutor(int n) {
        return java.util.concurrent.Executors.newFixedThreadPool(n, new java.util.concurrent.ThreadFactory() {
            private final AtomicLong counter = new AtomicLong(0L);

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "TestHttp-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
    }

    private static void testNetworkCap() throws Exception {
        final int port = 0;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final byte[] body = new byte[64 * 1024];
        for (int i = 0; i < body.length; i++) body[i] = (byte) i;
        server.createContext("/data", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                exchange.sendResponseHeaders(200, body.length);
                OutputStream out = exchange.getResponseBody();
                try {
                    out.write(body);
                } finally {
                    out.close();
                }
            }
        });
        final java.util.concurrent.ExecutorService executor = newDaemonExecutor(6);
        server.setExecutor(executor);
        server.start();
        try {
            int actualPort = server.getAddress().getPort();
            NetworkBurner burner = new NetworkBurner();
            burner.setUrls(new String[]{"http://127.0.0.1:" + actualPort + "/data"});
            long cap = 500_000L;
            LoadSettings settings = new LoadSettings(1, 100, 0, 0, 0, 4, 0L, cap);
            burner.configure(settings);
            burner.start();
            long deadline = System.currentTimeMillis() + 8000L;
            while (System.currentTimeMillis() < deadline && !burner.isLimitReached()) {
                Thread.sleep(20L);
            }
            long bytesAtLimit = burner.getBytes();
            boolean reached = burner.isLimitReached();
            burner.stop();
            check(reached, "network cap should be reached");
            check(bytesAtLimit <= cap, "network bytes must not exceed cap: " + bytesAtLimit);
            check(bytesAtLimit == cap, "network bytes should exactly fill cap, got " + bytesAtLimit);
            check(NetworkBurner.STATE_LIMIT.equals(burner.getState()) || !burner.isRunning(),
                    "network state after stop");

            NetworkBurner unlimited = new NetworkBurner();
            unlimited.setUrls(new String[]{"http://127.0.0.1:" + actualPort + "/data"});
            unlimited.configure(new LoadSettings(1, 100, 0, 0, 0, 2, 0L, NetworkBurner.UNLIMITED_BYTES));
            unlimited.start();
            long unlimitedDeadline = System.currentTimeMillis() + 6000L;
            while (System.currentTimeMillis() < unlimitedDeadline && unlimited.getBytes() < 400_000L) {
                Thread.sleep(20L);
            }
            long unlimitedBytes = unlimited.getBytes();
            boolean unlimitedLimit = unlimited.isLimitReached();
            boolean unlimitedFlag = unlimited.isUnlimited();
            unlimited.stop();
            check(unlimitedBytes >= 400_000L, "unlimited network should keep downloading: " + unlimitedBytes);
            check(!unlimitedLimit, "unlimited network must not hit limit");
            check(unlimitedFlag, "unlimited flag true");
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static void testNetworkRateLimitAndCancel() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final byte[] body = new byte[64 * 1024];
        server.createContext("/data", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                exchange.sendResponseHeaders(200, body.length);
                OutputStream out = exchange.getResponseBody();
                try {
                    out.write(body);
                } finally {
                    out.close();
                }
            }
        });
        final java.util.concurrent.ExecutorService executor = newDaemonExecutor(4);
        server.setExecutor(executor);
        server.start();
        try {
            int port = server.getAddress().getPort();
            NetworkBurner burner = new NetworkBurner();
            burner.setUrls(new String[]{"http://127.0.0.1:" + port + "/data"});
            LoadSettings settings = new LoadSettings(1, 100, 0, 0, 0, 2, 100_000L, 5_000_000L);
            burner.configure(settings);
            long t0 = System.currentTimeMillis();
            burner.start();
            Thread.sleep(1200L);
            long elapsed = System.currentTimeMillis() - t0;
            long bytes = burner.getBytes();
            burner.stop();
            check(bytes > 0L, "rate-limited network should download some bytes");
            check(bytes < 450_000L, "rate limit should cap ~100KB/s over " + elapsed + "ms, got " + bytes);
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }

        // Connection failure should not hang stop()
        NetworkBurner failing = new NetworkBurner();
        failing.setUrls(new String[]{"http://127.0.0.1:1/unreachable"});
        failing.configure(new LoadSettings(1, 100, 0, 0, 0, 2, 0L, 1_000_000L));
        failing.start();
        Thread.sleep(300L);
        long stopStart = System.currentTimeMillis();
        failing.stop();
        long stopMs = System.currentTimeMillis() - stopStart;
        check(stopMs < 2000L, "network stop responsive on failure, took " + stopMs + "ms");
        check(!failing.isRunning(), "network stopped after failure");
    }

    private static int countThreads(String prefix) {
        int count = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName() != null && t.getName().startsWith(prefix)) count++;
        }
        return count;
    }

    private static void testCpuRapidRestartNoThreadLeak() throws Exception {
        int base = countThreads("HeatCpu-");
        CpuBurner burner = new CpuBurner();
        burner.configure(new LoadSettings(2, 30, 0, 0, 0, 1, 0, 1));
        for (int i = 0; i < 8; i++) {
            burner.start();
            Thread.sleep(40L);
            burner.stop();
        }
        Thread.sleep(400L);
        int after = countThreads("HeatCpu-");
        check(after <= base, "rapid CPU restart leaked threads: base=" + base + " after=" + after);
        check(!burner.isRunning(), "CPU stopped after rapid restart");
    }

    private static void testNetworkRapidRestartNoThreadLeak() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final byte[] body = new byte[64 * 1024];
        server.createContext("/data", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                exchange.sendResponseHeaders(200, body.length);
                OutputStream out = exchange.getResponseBody();
                try {
                    out.write(body);
                } finally {
                    out.close();
                }
            }
        });
        final java.util.concurrent.ExecutorService executor = newDaemonExecutor(4);
        server.setExecutor(executor);
        server.start();
        try {
            int port = server.getAddress().getPort();
            int base = countThreads("HeatNet-");
            NetworkBurner burner = new NetworkBurner();
            burner.setUrls(new String[]{"http://127.0.0.1:" + port + "/data"});
            burner.configure(new LoadSettings(1, 100, 0, 0, 0, 3, 0L, 5_000_000L));
            for (int i = 0; i < 4; i++) {
                burner.start();
                Thread.sleep(60L);
                burner.stop();
            }
            Thread.sleep(500L);
            int after = countThreads("HeatNet-");
            check(after <= base, "rapid network restart leaked threads: base=" + base + " after=" + after);
            check(!burner.isRunning(), "network stopped after rapid restart");
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static void testBenchmarkStats() {
        List<Double> empty = new ArrayList<Double>();
        check(Double.isNaN(BenchmarkStats.median(empty)), "empty median NaN");
        List<Double> odd = new ArrayList<Double>();
        odd.add(300.0); odd.add(100.0); odd.add(200.0);
        checkNear(BenchmarkStats.median(odd), 200.0, 1e-9, "odd median");
        checkNear(BenchmarkStats.min(odd), 100.0, 1e-9, "min");
        checkNear(BenchmarkStats.max(odd), 300.0, 1e-9, "max");
        checkNear(BenchmarkStats.variationPercent(odd), 100.0, 1e-9, "variation (300-100)/200");
        List<Double> even = new ArrayList<Double>();
        even.add(4.0); even.add(1.0); even.add(3.0); even.add(2.0);
        checkNear(BenchmarkStats.median(even), 2.5, 1e-9, "even median");
        List<Double> withNaN = new ArrayList<Double>();
        withNaN.add(10.0); withNaN.add(Double.NaN); withNaN.add(20.0);
        checkNear(BenchmarkStats.median(withNaN), 15.0, 1e-9, "NaN filtered");
        checkNear(BenchmarkStats.variationPercent(withNaN), 66.6666667, 1e-4, "variation with NaN filtered");
        List<Double> one = new ArrayList<Double>();
        one.add(42.0);
        checkNear(BenchmarkStats.variationPercent(one), 0.0, 1e-9, "single round variation 0");
    }

    private static void testBenchmarkResultAndExport() throws Exception {
        BenchmarkResult r = new BenchmarkResult();
        r.name = "CPU \"quoted\"";
        r.category = "CPU";
        r.timestampMs = 1700000000000L;
        r.conditions = "device, Android";
        r.note = "line1\nline2";
        r.rounds = 3;
        r.initMs = 1234L;
        r.testDurationMs = 5000L;
        List<Double> values = new ArrayList<Double>();
        values.add(100.0); values.add(110.0); values.add(90.0); values.add(Double.NaN);
        r.applyStats(values);
        check(r.roundValues.size() == 3, "roundValues filters NaN");
        checkNear(r.median, 100.0, 1e-9, "result median");
        checkNear(r.min, 90.0, 1e-9, "result min");
        checkNear(r.max, 110.0, 1e-9, "result max");
        checkNear(r.variationPercent, 20.0, 1e-9, "result variation");
        r.success = true;
        r.metrics.add(new BenchmarkResult.Metric("吞吐", "100.00", "units/s", "min 90 / max 110"));
        r.curve.add(Float.valueOf(100f)); r.curve.add(Float.valueOf(105f));
        String text = r.toText();
        check(text.contains("中位数: 100.00"), "toText median");
        check(text.contains("初始化耗时: 1.23 s"), "toText init time");
        check(text.contains("正式测试耗时: 5.00 s"), "toText test time");
        check(text.contains("波动: 20.00 %"), "toText variation");

        BenchmarkResult failed = new BenchmarkResult();
        failed.name = "GPU, fail";
        failed.category = "GPU";
        failed.timestampMs = 1700000001000L;
        failed.success = false;
        failed.error = "已取消";
        failed.rounds = 1;
        failed.applyStats(new ArrayList<Double>());

        List<BenchmarkResult> list = new ArrayList<BenchmarkResult>();
        list.add(r); list.add(failed);
        Map<String, String> device = new LinkedHashMap<String, String>();
        device.put("summary", "Test Device · Android 17");
        device.put("manufacturer", "Test");
        device.put("model", "Phone");
        String json = BenchmarkExport.toJson(list, device, 1700000002000L);
        String csv = BenchmarkExport.toCsv(list, device, 1700000002000L);
        check(json.contains("\"app\": \"HeatUp\""), "json app");
        check(json.contains("\"version\": \"" + AppVersion.NAME + "\""), "json version");
        check(json.contains("CPU \\\"quoted\\\""), "json escaping quote");
        check(json.contains("\"median\": null"), "json null for NaN");
        check(csv.startsWith("timestamp_iso,timestamp_ms,app_version"), "csv header");
        check(csv.contains("CPU \"\"quoted\"\""), "csv escaping quote");
        check(csv.split("\r\n").length == 3, "csv header + 2 rows");
        File dir = new File("build/test-classes");
        if (!dir.exists()) dir.mkdirs();
        FileOutputStream jo = new FileOutputStream(new File(dir, "bench_export.json"));
        try {
            jo.write(json.getBytes("UTF-8"));
        } finally {
            jo.close();
        }
        FileOutputStream co = new FileOutputStream(new File(dir, "bench_export.csv"));
        try {
            co.write(csv.getBytes("UTF-8"));
        } finally {
            co.close();
        }
    }
}
