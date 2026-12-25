package com.lyrnox.heatup;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Repeatable micro-benchmarks with multi-round median statistics, explicit
 * parameters, initialization/test timing separation and real conditions.
 * No arbitrary composite score is produced.
 */
public final class BenchmarkEngine {
    public static final String CPU_WORKLOAD = "cpu-int-fp-mix-v1";
    public static final int CPU_CHUNK = 8192;
    public static final int MAX_ROUNDS = 5;
    public static final int MAX_STORAGE_MB = 512;
    public static final long STORAGE_RESERVE_BYTES = 64L * 1024L * 1024L;
    private static final AtomicBoolean STORAGE_BUSY = new AtomicBoolean();

    public interface Listener {
        void onProgress(String phase, String detail);
        void onResult(BenchmarkResult result);
    }

    private final Context context;
    private final ThermalMonitor thermal;
    private volatile long sink;

    public BenchmarkEngine(Context context) {
        this.context = context.getApplicationContext();
        this.thermal = new ThermalMonitor(this.context);
    }

    public String conditions() {
        ThermalMonitor.Reading r = thermal.read();
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        return String.format(Locale.US, "%s %s · Android %s (API %d) · %d cores · 电池 %s (%s) · 热状态 %s (%s) · %s",
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
                Runtime.getRuntime().availableProcessors(), fmtTemp(r.batteryTemp), r.batterySource,
                r.thermalLabel, r.thermalSource, time);
    }

    // ------------------------------------------------------------------ CPU

    private static long cpuWorkChunk(long iterations, long seed) {
        long x = seed ^ 0x9E3779B97F4A7C15L;
        if (x == 0L) x = 1L;
        double y = 0.5 + (seed & 1023L) * 0.000001;
        for (long i = 0L; i < iterations; i++) {
            x ^= (x << 13);
            x ^= (x >>> 7);
            x ^= (x << 17);
            y = Math.sin(y * 1.000001 + 0.000001) + Math.sqrt(Math.abs(y) + 1.0) * 0.5;
        }
        return x ^ Double.doubleToLongBits(y);
    }

    public BenchmarkResult runCpuBenchmark(int threads, int durationSec, boolean sustained,
                                           final Listener listener, AtomicBoolean cancelled) {
        return runCpuBenchmark(threads, durationSec, sustained, 1, listener, cancelled);
    }

    public BenchmarkResult runCpuBenchmark(int threads, int durationSec, boolean sustained,
                                           int rounds, final Listener listener,
                                           AtomicBoolean cancelled) {
        final int n = Math.max(1, threads);
        final int seconds = Math.max(3, Math.min(120, durationSec));
        final int nRounds = Math.max(1, Math.min(MAX_ROUNDS, rounds));
        BenchmarkResult result = new BenchmarkResult();
        result.name = n == 1 ? "CPU 单核" : (sustained ? "CPU 持续（多核）" : "CPU 多核");
        result.category = "CPU";
        result.timestampMs = System.currentTimeMillis();
        result.rounds = nRounds;
        result.params.put("threads", String.valueOf(n));
        result.params.put("durationSec", String.valueOf(seconds));
        result.params.put("sustained", String.valueOf(sustained));
        result.params.put("workload", CPU_WORKLOAD);
        result.conditions = conditions();
        result.note = "工作量单位=" + CPU_WORKLOAD + " 的迭代次数；多轮取中位数，波动=(最大-最小)/中位数；"
                + "初始化包含预热与线程建立，正式测试耗时不包含初始化。";
        try {
            if (listener != null) listener.onProgress("CPU 初始化", "JIT 预热中");
            long initNs = 0L;
            long warmStart = System.nanoTime();
            if (!isCancelled(cancelled)) sink ^= cpuWorkChunk(200000L, 7L);
            initNs += System.nanoTime() - warmStart;
            long formalNs = 0L;
            long totalUnitsSum = 0L;
            List<Double> rates = new ArrayList<Double>();
            List<List<Float>> curves = new ArrayList<List<Float>>();
            boolean aborted = false;
            for (int round = 0; round < nRounds; round++) {
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                final int roundNo = round + 1;
                if (listener != null) {
                    listener.onProgress("CPU 测试中", "第 " + roundNo + "/" + nRounds + " 轮");
                }
                final AtomicBoolean stop = new AtomicBoolean(false);
                final AtomicLong endNsRef = new AtomicLong(0L);
                final AtomicLong roundUnits = new AtomicLong(0L);
                final CountDownLatch ready = new CountDownLatch(n);
                final CountDownLatch start = new CountDownLatch(1);
                Thread[] workers = new Thread[n];
                long setupStart = System.nanoTime();
                for (int i = 0; i < n; i++) {
                    final int id = i;
                    Thread t = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            ready.countDown();
                            try {
                                start.await(); // coordinator releases this gate even on setup failure
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                return;
                            }
                            long checksum = id * 31L + 1L;
                            long totalUnits = 0L;
                            long pendingUnits = 0L;
                            while (!stop.get() && !isCancelled(cancelled)) {
                                long end = endNsRef.get();
                                if (end != 0L && System.nanoTime() >= end) break;
                                checksum ^= cpuWorkChunk(CPU_CHUNK, checksum + totalUnits + id);
                                totalUnits += CPU_CHUNK;
                                pendingUnits += CPU_CHUNK;
                                if (pendingUnits >= 65536L) {
                                    roundUnits.addAndGet(pendingUnits);
                                    pendingUnits = 0L;
                                }
                            }
                            if (pendingUnits > 0L) roundUnits.addAndGet(pendingUnits);
                            sink ^= checksum;
                        }
                    }, "BenchCpu-" + i);
                    t.setDaemon(true);
                    t.setPriority(Thread.MAX_PRIORITY);
                    workers[i] = t;
                }
                try {
                    for (Thread t : workers) t.start();
                    if (!ready.await(5, TimeUnit.SECONDS) || isCancelled(cancelled)) {
                        stop.set(true);
                        start.countDown();
                        result.error = isCancelled(cancelled) ? "已取消" : "CPU 线程初始化超时";
                        aborted = true;
                        joinAll(workers, 1000L);
                        break;
                    }
                    initNs += System.nanoTime() - setupStart;
                    long startNs = System.nanoTime();
                    long endNs = startNs + seconds * 1_000_000_000L;
                    endNsRef.set(endNs);
                    start.countDown();
                    List<Float> curve = new ArrayList<Float>();
                    long lastSampleNs = startNs;
                    long lastSampleUnits = 0L;
                    while (!isCancelled(cancelled) && System.nanoTime() < endNs) {
                        sleepQuiet(50L);
                        long now = System.nanoTime();
                        if (now - lastSampleNs >= 1_000_000_000L) {
                            long units = roundUnits.get();
                            double dt = (now - lastSampleNs) / 1_000_000_000.0;
                            float rate = (float) ((units - lastSampleUnits) / dt);
                            curve.add(Float.valueOf(rate));
                            lastSampleNs = now;
                            lastSampleUnits = units;
                            if (listener != null) {
                                listener.onProgress("CPU 测试中", "第 " + roundNo + "/" + nRounds
                                        + " 轮 · " + n + " 线程 · "
                                        + String.format(Locale.US, "%.1f 万单位/s", rate / 10000.0));
                            }
                        }
                    }
                    boolean wasCancelled = isCancelled(cancelled);
                    stop.set(true);
                    long endWallNs = System.nanoTime();
                    boolean stopped = joinAll(workers, 1500L);
                    formalNs += Math.max(0L, endWallNs - startNs);
                    if (wasCancelled || isCancelled(cancelled)) {
                        result.error = "已取消";
                        aborted = true;
                        break;
                    }
                    long units = roundUnits.get();
                    if (!stopped || units == 0L) {
                        result.error = !stopped ? "CPU 线程退出超时" : "CPU 无有效工作量";
                        aborted = true;
                        break;
                    }
                    totalUnitsSum += units;
                    double elapsed = Math.max(0.001, (endWallNs - startNs) / 1_000_000_000.0);
                    double rate = units / elapsed;
                    rates.add(Double.valueOf(rate));
                    curves.add(curve);
                } catch (Throwable t) {
                    stop.set(true);
                    start.countDown();
                    joinAll(workers, 1000L);
                    if (t instanceof InterruptedException) Thread.currentThread().interrupt();
                    result.error = isCancelled(cancelled) ? "已取消" : "CPU 线程错误: " + describe(t);
                    aborted = true;
                    break;
                }
            }
            result.initMs = initNs / 1_000_000L;
            result.testDurationMs = formalNs / 1_000_000L;
            result.applyStats(rates);
            if (aborted && result.error.length() == 0) result.error = "测试未完成";
            if (rates.size() < nRounds && result.error.length() == 0) {
                result.error = "有效轮次不足 " + rates.size() + "/" + nRounds;
            }
            result.success = result.error.length() == 0 && rates.size() == nRounds;
            result.curve.addAll(averageCurves(curves));
            result.metrics.add(new BenchmarkResult.Metric("线程数", String.valueOf(n), ""));
            result.metrics.add(new BenchmarkResult.Metric("单轮时长", String.valueOf(seconds), "s"));
            result.metrics.add(new BenchmarkResult.Metric("总工作量", String.valueOf(totalUnitsSum), "units"));
            if (!Double.isNaN(result.median)) {
                result.metrics.add(new BenchmarkResult.Metric("中位吞吐",
                        String.format(Locale.US, "%.1f", result.median), "units/s",
                        "min " + fmt(result.min) + " / max " + fmt(result.max)
                                + " / 波动 " + fmt(result.variationPercent) + "%"));
                result.metrics.add(new BenchmarkResult.Metric("每轮吞吐", joinDoubles(rates), "units/s"));
            }
            if (result.curve.size() >= 2) {
                float first = result.curve.get(0);
                float last = result.curve.get(result.curve.size() - 1);
                float min = first;
                float max = first;
                for (Float v : result.curve) {
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
                result.metrics.add(new BenchmarkResult.Metric("每秒曲线统计",
                        "首 " + fmt(first) + " / 末 " + fmt(last) + " / 最低 " + fmt(min) + " / 最高 " + fmt(max),
                        "units/s"));
            }
        } catch (Throwable t) {
            result.success = false;
            result.error = describe(t);
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // ------------------------------------------------------------------ GPU

    public BenchmarkResult runGpuBenchmark(int durationSec, final Listener listener,
                                           AtomicBoolean cancelled) {
        return runGpuBenchmark(durationSec, 1, listener, cancelled);
    }

    public BenchmarkResult runGpuBenchmark(int durationSec, int rounds, final Listener listener,
                                           AtomicBoolean cancelled) {
        final int seconds = Math.max(2, Math.min(60, durationSec));
        final int nRounds = Math.max(1, Math.min(MAX_ROUNDS, rounds));
        BenchmarkResult result = new BenchmarkResult();
        result.name = "GPU 渲染吞吐";
        result.category = "GPU";
        result.timestampMs = System.currentTimeMillis();
        result.rounds = nRounds;
        result.params.put("durationSec", String.valueOf(seconds));
        result.params.put("rounds", String.valueOf(nRounds));
        result.params.put("configs", "256x256/64,512x512/128,1024x1024/256");
        result.conditions = conditions();
        result.note = "像素×循环/s = fps × 分辨率² × shader loops；使用 EGL pbuffer 离屏渲染；"
                + "多轮取中位数，波动=(最大-最小)/中位数；初始化耗时为 EGL/首帧建立时间。";
        int[][] configs = new int[][]{{256, 64}, {512, 128}, {1024, 256}};
        long initNs = 0L;
        long formalNs = 0L;
        List<Double> sustainedValues = new ArrayList<Double>();
        boolean anySuccess = false;
        try {
            outer:
            for (int idx = 0; idx < configs.length; idx++) {
                final int size = configs[idx][0];
                final int loops = configs[idx][1];
                final boolean isLast = idx == configs.length - 1;
                List<Double> values = new ArrayList<Double>();
                List<List<Float>> curves = new ArrayList<List<Float>>();
                for (int round = 0; round < nRounds; round++) {
                    if (isCancelled(cancelled)) {
                        result.error = "已取消";
                        break outer;
                    }
                    final int roundNo = round + 1;
                    if (listener != null) {
                        listener.onProgress("GPU 测试", size + "×" + size + " · " + loops
                                + " loops · 第 " + roundNo + "/" + nRounds + " 轮");
                    }
                    GpuBurner burner = new GpuBurner();
                    long initStart = System.nanoTime();
                    try {
                        LoadSettings settings = new LoadSettings(1, 100, size, loops, 0, 1, 0L, 1L);
                        burner.configure(settings);
                        burner.start();
                        long waitStart = System.nanoTime();
                        while (!isCancelled(cancelled) && !burner.isRunning()
                                && System.nanoTime() - waitStart < 5_000_000_000L) {
                            String state = burner.getState();
                            if (LoadModule.STATE_ERROR.equals(state)
                                    || LoadModule.STATE_UNAVAILABLE.equals(state)) break;
                            sleepQuiet(20L);
                        }
                        initNs += System.nanoTime() - initStart;
                        if (!burner.isRunning()) {
                            String err = burner.getError();
                            result.error = isCancelled(cancelled) ? "已取消"
                                    : "GPU 初始化失败: "
                                    + (err == null || err.length() == 0 ? "超时或不可用" : err);
                            break outer;
                        }
                        long startFrames = burner.getFrameCount();
                        long startNs = System.nanoTime();
                        long endNs = startNs + seconds * 1_000_000_000L;
                        long lastSampleNs = startNs;
                        long lastSampleFrames = startFrames;
                        List<Float> curve = new ArrayList<Float>();
                        while (!isCancelled(cancelled) && burner.isRunning() && System.nanoTime() < endNs) {
                            sleepQuiet(50L);
                            long now = System.nanoTime();
                            if (now - lastSampleNs >= 1_000_000_000L) {
                                long frames = burner.getFrameCount();
                                double dt = (now - lastSampleNs) / 1_000_000_000.0;
                                float fps = (float) ((frames - lastSampleFrames) / dt);
                                curve.add(Float.valueOf(fps));
                                lastSampleNs = now;
                                lastSampleFrames = frames;
                                if (listener != null) {
                                    listener.onProgress("GPU 测试中", size + "² · " + loops + " loops · 第 "
                                            + roundNo + "/" + nRounds + " 轮 · "
                                            + String.format(Locale.US, "%.1f fps", fps));
                                }
                            }
                        }
                        boolean wasCancelled = isCancelled(cancelled);
                        long endTimeNs = System.nanoTime();
                        long endFrames = burner.getFrameCount();
                        if (wasCancelled) {
                            result.error = "已取消";
                            break outer;
                        }
                        if (!burner.isRunning() || endFrames <= startFrames) {
                            String error = burner.getError();
                            result.error = "GPU 测试失败: " + (error.isEmpty() ? "渲染中断或无新帧" : error);
                            break outer;
                        }
                        formalNs += Math.max(0L, endTimeNs - startNs);
                        double elapsed = Math.max(0.001, (endTimeNs - startNs) / 1_000_000_000.0);
                        long frames = Math.max(0L, endFrames - startFrames);
                        double fps = frames / elapsed;
                        values.add(Double.valueOf(fps));
                        curves.add(curve);
                        anySuccess = true;
                    } finally {
                        burner.stop();
                    }
                }
                if (values.isEmpty()) {
                    if (result.error.length() == 0) result.error = "GPU 不可用";
                    break;
                }
                double median = BenchmarkStats.median(values);
                double throughput = median * (double) size * (double) size * (double) loops;
                result.metrics.add(new BenchmarkResult.Metric(
                        size + "×" + size + " / " + loops + " loops",
                        String.format(Locale.US, "%.1f fps · %.2f G/s", median, throughput / 1_000_000_000.0),
                        "像素×循环/s",
                        "min " + fmt(BenchmarkStats.min(values)) + " fps / max "
                                + fmt(BenchmarkStats.max(values)) + " fps / 波动 "
                                + fmt(BenchmarkStats.variationPercent(values)) + "%"));
                if (isLast) {
                    sustainedValues.addAll(values);
                    result.curve.addAll(averageCurves(curves));
                }
            }
            result.initMs = initNs / 1_000_000L;
            result.testDurationMs = formalNs / 1_000_000L;
            result.applyStats(sustainedValues);
            if (result.error.length() == 0 && sustainedValues.size() < nRounds) {
                result.error = "有效轮次不足 " + sustainedValues.size() + "/" + nRounds;
            }
            result.success = anySuccess && result.error.length() == 0
                    && sustainedValues.size() == nRounds;
            if (!result.success && result.error.length() == 0) {
                result.error = isCancelled(cancelled) ? "已取消" : "GPU 不可用";
            }
            if (!Double.isNaN(result.median)) {
                result.metrics.add(new BenchmarkResult.Metric("持续配置中位帧率",
                        String.format(Locale.US, "%.1f", result.median), "fps",
                        "min " + fmt(result.min) + " / max " + fmt(result.max)
                                + " / 波动 " + fmt(result.variationPercent) + "%"));
                result.metrics.add(new BenchmarkResult.Metric("每轮帧率", joinDoubles(sustainedValues), "fps"));
            }
            if (result.curve.size() >= 2) {
                result.note += " 持续曲线为 1024×1024 / 256 loops 的多轮平均每秒帧率。";
            }
        } catch (Throwable t) {
            result.success = false;
            result.error = describe(t);
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // --------------------------------------------------------------- Memory

    public BenchmarkResult runMemoryBenchmark(final Listener listener, AtomicBoolean cancelled) {
        return runMemoryBenchmark(1, listener, cancelled);
    }

    public BenchmarkResult runMemoryBenchmark(int rounds, final Listener listener,
                                              AtomicBoolean cancelled) {
        final int nRounds = Math.max(1, Math.min(MAX_ROUNDS, rounds));
        BenchmarkResult result = new BenchmarkResult();
        result.name = "内存带宽";
        result.category = "Memory";
        result.timestampMs = System.currentTimeMillis();
        result.rounds = nRounds;
        result.params.put("rounds", String.valueOf(nRounds));
        result.conditions = conditions();
        result.note = "单线程 Java int[] 顺序写/读与随机读改写；多轮取中位数，波动=(最大-最小)/中位数；"
                + "初始化包含数组分配与预热，正式测试耗时不包含初始化；结果受 JIT/GC 影响。";
        int length = 16 * 1024 * 1024; // 64 MB
        long maxMem = Runtime.getRuntime().maxMemory();
        if (maxMem > 0L && maxMem < 160L * 1024L * 1024L) length = 8 * 1024 * 1024;
        final int len = length;
        result.params.put("bufferMB", String.valueOf(len * 4L / 1048576L));
        try {
            if (listener != null) listener.onProgress("内存初始化", "分配 " + (len * 4L / 1048576L) + " MB");
            if (isCancelled(cancelled)) throw new InterruptedException();
            long initStart = System.nanoTime();
            final int[] array = new int[len];
            for (int i = 0; i < len; i += 4096) array[i] = i;
            sink ^= array[0];
            long initNs = System.nanoTime() - initStart;
            long formalNs = 0L;
            List<Double> writeBws = new ArrayList<Double>();
            List<Double> readBws = new ArrayList<Double>();
            List<Double> randMops = new ArrayList<Double>();
            final int mask = len - 1;
            final int randomOps = 2_000_000;
            boolean aborted = false;
            for (int round = 0; round < nRounds; round++) {
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                final int roundNo = round + 1;
                if (listener != null) {
                    listener.onProgress("内存测试", "第 " + roundNo + "/" + nRounds + " 轮");
                }
                long roundStart = System.nanoTime();
                long t0 = System.nanoTime();
                for (int i = 0; i < len; i++) {
                    array[i] = i * 1664525 + 1013904223;
                    if ((i & 0x3FFFF) == 0 && isCancelled(cancelled)) break;
                }
                long t1 = System.nanoTime();
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                long sum = 0L;
                for (int i = 0; i < len; i++) {
                    sum += array[i];
                    if ((i & 0x3FFFF) == 0 && isCancelled(cancelled)) break;
                }
                long t2 = System.nanoTime();
                sink ^= sum;
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                int x = 0x1234567;
                long t3 = System.nanoTime();
                for (int i = 0; i < randomOps; i++) {
                    x ^= (x << 13);
                    x ^= (x >>> 17);
                    x ^= (x << 5);
                    int idx = x & mask;
                    int old = array[idx];
                    array[idx] = old ^ 0x5A5A5A5A;
                    sum += old;
                    if ((i & 0xFFFF) == 0 && isCancelled(cancelled)) break;
                }
                long t4 = System.nanoTime();
                sink ^= sum;
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                formalNs += Math.max(0L, t4 - roundStart);
                double bytes = len * 4.0;
                writeBws.add(Double.valueOf(bytes / Math.max(1e-9, (t1 - t0) / 1e9) / 1e9));
                readBws.add(Double.valueOf(bytes / Math.max(1e-9, (t2 - t1) / 1e9) / 1e9));
                randMops.add(Double.valueOf(randomOps / Math.max(1e-9, (t4 - t3) / 1e9) / 1e6));
            }
            result.initMs = initNs / 1_000_000L;
            result.testDurationMs = formalNs / 1_000_000L;
            result.applyStats(writeBws);
            if (aborted && result.error.length() == 0) result.error = "测试未完成";
            if (writeBws.size() < nRounds && result.error.length() == 0) {
                result.error = "有效轮次不足 " + writeBws.size() + "/" + nRounds;
            }
            result.success = result.error.length() == 0 && writeBws.size() == nRounds;
            result.metrics.add(new BenchmarkResult.Metric("缓冲区", String.valueOf(len * 4L / 1048576L), "MB"));
            addStatMetric(result, "顺序写带宽（中位）", writeBws, "GB/s", 2);
            addStatMetric(result, "顺序读带宽（中位）", readBws, "GB/s", 2);
            addStatMetric(result, "随机读改写（中位）", randMops, "M ops/s", 2);
            if (!writeBws.isEmpty()) {
                result.metrics.add(new BenchmarkResult.Metric("每轮顺序写", joinDoubles(writeBws), "GB/s"));
            }
        } catch (Throwable t) {
            result.success = false;
            result.error = isCancelled(cancelled) ? "已取消" : describe(t);
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // -------------------------------------------------------------- Storage

    public BenchmarkResult runStorageBenchmark(long sizeMb, final Listener listener,
                                               AtomicBoolean cancelled) {
        return runStorageBenchmark(sizeMb, 1, listener, cancelled);
    }

    public BenchmarkResult runStorageBenchmark(long sizeMb, int rounds,
                                               final Listener listener, AtomicBoolean cancelled) {
        final long clampedMb = Math.max(16L, Math.min(MAX_STORAGE_MB, sizeMb));
        final long sizeBytes = clampedMb * 1024L * 1024L;
        final int nRounds = Math.max(1, Math.min(MAX_ROUNDS, rounds));
        BenchmarkResult result = new BenchmarkResult();
        result.name = "存储 IO（应用私有 cacheDir）";
        result.category = "Storage";
        result.timestampMs = System.currentTimeMillis();
        result.rounds = nRounds;
        result.params.put("sizeMB", String.valueOf(clampedMb));
        result.params.put("rounds", String.valueOf(nRounds));
        result.conditions = conditions();
        result.note = "顺序 1MB 缓冲；随机 4KB 块，写测试包含 fsync；多轮取中位数，波动=(最大-最小)/中位数；"
                + "临时目录为应用私有 cacheDir/heatup_bench，测试结束自动删除文件并清理旧临时文件。";
        File dir = new File(context.getCacheDir(), "heatup_bench");
        File file = null;
        // Stale-file cleanup must not unlink another Activity's active run.
        if (isCancelled(cancelled) || !STORAGE_BUSY.compareAndSet(false, true)) {
            result.error = isCancelled(cancelled) ? "已取消" : "存储测试正在运行";
            if (listener != null) listener.onResult(result);
            return result;
        }
        try {
            long initStart = System.nanoTime();
            if (!dir.exists() && !dir.mkdirs()) {
                result.error = "无法创建私有临时目录: " + dir.getAbsolutePath();
                if (listener != null) listener.onResult(result);
                return result;
            }
            File[] stale = dir.listFiles();
            if (stale != null) {
                for (File old : stale) {
                    if (old != null && old.getName().startsWith("run_") && old.getName().endsWith(".tmp")
                            && old.isFile() && !old.delete()) {
                        result.note += " 旧临时文件删除失败: " + old.getName();
                    }
                }
            }
            long usable = dir.getUsableSpace();
            if (usable > 0L && usable < sizeBytes + STORAGE_RESERVE_BYTES) {
                result.error = "可用空间不足: " + (usable / 1048576L) + " MB（需要 "
                        + (clampedMb + STORAGE_RESERVE_BYTES / 1048576L) + " MB）";
                if (listener != null) listener.onResult(result);
                return result;
            }
            byte[] block = new byte[1024 * 1024];
            for (int i = 0; i < block.length; i++) block[i] = (byte) (i * 31 + 7);
            byte[] readBuf = new byte[1024 * 1024];
            file = File.createTempFile("run_", ".tmp", dir);
            long initNs = System.nanoTime() - initStart;
            long formalNs = 0L;
            List<Double> seqWs = new ArrayList<Double>();
            List<Double> seqRs = new ArrayList<Double>();
            List<Double> randWs = new ArrayList<Double>();
            List<Double> randRs = new ArrayList<Double>();
            final int randomOps = 2000;
            final int blockSize = 4096;
            boolean aborted = false;
            for (int round = 0; round < nRounds; round++) {
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                final int roundNo = round + 1;
                if (listener != null) {
                    listener.onProgress("存储测试", "第 " + roundNo + "/" + nRounds
                            + " 轮 · 顺序写 " + clampedMb + " MB");
                }
                long roundStart = System.nanoTime();
                long written = 0L;
                long t0, t1;
                try (FileOutputStream out = new FileOutputStream(file)) {
                    t0 = System.nanoTime();
                    while (written < sizeBytes && !isCancelled(cancelled)) {
                        int len = (int) Math.min(block.length, sizeBytes - written);
                        out.write(block, 0, len);
                        written += len;
                    }
                    if (!isCancelled(cancelled)) out.getFD().sync();
                    t1 = System.nanoTime();
                }
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                if (listener != null) listener.onProgress("存储测试", "第 " + roundNo + "/" + nRounds + " 轮 · 顺序读");
                long readTotal = 0L;
                long checksum = 0L;
                long t2;
                long t3;
                try (FileInputStream in = new FileInputStream(file)) {
                    t2 = System.nanoTime();
                    int n;
                    while ((n = in.read(readBuf)) > 0) {
                        readTotal += n;
                        for (int i = 0; i < n; i += 4096) checksum += readBuf[i];
                        if (isCancelled(cancelled)) break;
                    }
                    t3 = System.nanoTime();
                }
                sink ^= checksum;
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                if (readTotal != sizeBytes) {
                    result.error = "存储测试读取长度不符";
                    break;
                }
                if (listener != null) listener.onProgress("存储测试", "第 " + roundNo + "/" + nRounds + " 轮 · 随机 4KB");
                double seqW, seqR, randW, randR;
                try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                    int x = 0x13579B;
                    long maxOffset = Math.max(0L, sizeBytes - blockSize);
                    long t4 = System.nanoTime();
                    for (int i = 0; i < randomOps; i++) {
                        x ^= (x << 13);
                        x ^= (x >>> 17);
                        x ^= (x << 5);
                        long offset = (Math.abs((long) x) * 4096L) % Math.max(4096L, maxOffset);
                        offset = (offset / blockSize) * blockSize;
                        raf.seek(offset);
                        raf.write(block, 0, blockSize);
                        if ((i & 255) == 0 && isCancelled(cancelled)) break;
                    }
                    if (!isCancelled(cancelled)) raf.getFD().sync();
                    long t5 = System.nanoTime();
                    if (isCancelled(cancelled)) {
                        result.error = "已取消";
                        aborted = true;
                        break;
                    }
                    raf.seek(0L);
                    long t6 = System.nanoTime();
                    for (int i = 0; i < randomOps; i++) {
                        x ^= (x << 13);
                        x ^= (x >>> 17);
                        x ^= (x << 5);
                        long offset = (Math.abs((long) x) * 4096L) % Math.max(4096L, maxOffset);
                        offset = (offset / blockSize) * blockSize;
                        raf.seek(offset);
                        raf.readFully(readBuf, 0, blockSize);
                        checksum += readBuf[0];
                        if ((i & 255) == 0 && isCancelled(cancelled)) break;
                    }
                    long t7 = System.nanoTime();
                    sink ^= checksum;
                    formalNs += Math.max(0L, t7 - roundStart);
                    seqW = (written / 1048576.0) / Math.max(1e-9, (t1 - t0) / 1e9);
                    seqR = (readTotal / 1048576.0) / Math.max(1e-9, (t3 - t2) / 1e9);
                    randW = randomOps / Math.max(1e-9, (t5 - t4) / 1e9);
                    randR = randomOps / Math.max(1e-9, (t7 - t6) / 1e9);
                }
                if (isCancelled(cancelled)) {
                    result.error = "已取消";
                    aborted = true;
                    break;
                }
                seqWs.add(Double.valueOf(seqW));
                seqRs.add(Double.valueOf(seqR));
                randWs.add(Double.valueOf(randW));
                randRs.add(Double.valueOf(randR));
            }
            result.initMs = initNs / 1_000_000L;
            result.testDurationMs = formalNs / 1_000_000L;
            result.applyStats(seqWs);
            if (aborted && result.error.length() == 0) result.error = "测试未完成";
            if (seqWs.size() < nRounds && result.error.length() == 0) {
                result.error = "有效轮次不足 " + seqWs.size() + "/" + nRounds;
            }
            result.success = result.error.length() == 0 && seqWs.size() == nRounds;
            result.metrics.add(new BenchmarkResult.Metric("测试文件", String.valueOf(clampedMb), "MB"));
            addStatMetric(result, "顺序写（含 fsync，中位）", seqWs, "MB/s", 1);
            addStatMetric(result, "顺序读（中位）", seqRs, "MB/s", 1);
            addStatMetric(result, "随机 4KB 写（中位）", randWs, "IOPS", 0);
            addStatMetric(result, "随机 4KB 读（中位）", randRs, "IOPS", 0);
            if (!seqWs.isEmpty()) {
                result.metrics.add(new BenchmarkResult.Metric("每轮顺序写", joinDoubles(seqWs), "MB/s"));
            }
            result.note += " 临时目录: " + dir.getAbsolutePath();
        } catch (Throwable t) {
            result.success = false;
            result.error = isCancelled(cancelled) ? "已取消" : describe(t);
        } finally {
            try {
                if (file != null && file.exists() && !file.delete()) {
                    result.note += " 临时文件删除失败: " + file.getAbsolutePath();
                }
                File[] remaining = dir.listFiles();
                if (remaining != null && remaining.length == 0) dir.delete();
            } catch (SecurityException e) {
                result.note += " 临时文件清理失败: " + describe(e);
            } finally {
                STORAGE_BUSY.set(false);
            }
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // -------------------------------------------------------------- helpers

    private static void addStatMetric(BenchmarkResult result, String label, List<Double> values,
                                      String unit, int decimals) {
        if (values == null || values.isEmpty()) return;
        double med = BenchmarkStats.median(values);
        double min = BenchmarkStats.min(values);
        double max = BenchmarkStats.max(values);
        double var = BenchmarkStats.variationPercent(values);
        result.metrics.add(new BenchmarkResult.Metric(label,
                String.format(Locale.US, "%." + decimals + "f", med), unit,
                "min " + String.format(Locale.US, "%." + decimals + "f", min)
                        + " / max " + String.format(Locale.US, "%." + decimals + "f", max)
                        + " / 波动 " + fmt(var) + "%"));
    }

    private static List<Float> averageCurves(List<List<Float>> curves) {
        List<Float> out = new ArrayList<Float>();
        if (curves == null || curves.isEmpty()) return out;
        int maxLen = 0;
        for (List<Float> c : curves) if (c != null && c.size() > maxLen) maxLen = c.size();
        for (int i = 0; i < maxLen; i++) {
            double sum = 0.0;
            int count = 0;
            for (List<Float> c : curves) {
                if (c != null && i < c.size()) {
                    sum += c.get(i).doubleValue();
                    count++;
                }
            }
            if (count > 0) out.add(Float.valueOf((float) (sum / count)));
        }
        return out;
    }

    private static boolean isCancelled(AtomicBoolean cancelled) {
        return (cancelled != null && cancelled.get()) || Thread.currentThread().isInterrupted();
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean joinAll(Thread[] threads, long timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        for (Thread t : threads) {
            if (t == null) continue;
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) break;
            try {
                TimeUnit.NANOSECONDS.timedJoin(t, remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        boolean stopped = true;
        for (Thread t : threads) {
            if (t != null && t.isAlive()) {
                t.interrupt();
                stopped = false;
            }
        }
        return stopped;
    }

    private static String joinDoubles(List<Double> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(fmt(values.get(i)));
        }
        return sb.toString();
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String msg = t.getMessage();
        return t.getClass().getSimpleName() + (msg == null || msg.length() == 0 ? "" : ": " + msg);
    }

    private static String fmt(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "N/A";
        return String.format(Locale.US, "%.2f", value);
    }

    private static String fmtTemp(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "N/A";
        return String.format(Locale.US, "%.1f°C", value);
    }
}
