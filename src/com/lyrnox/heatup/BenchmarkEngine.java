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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Repeatable micro-benchmarks with explicit parameters and conditions.
 * Results are raw throughput numbers; no arbitrary composite score is produced.
 */
public final class BenchmarkEngine {
    public static final String CPU_WORKLOAD = "cpu-int-fp-mix-v1";
    public static final int CPU_CHUNK = 8192;

    public interface Listener {
        void onProgress(String phase, String detail);
        void onResult(BenchmarkResult result);
    }

    public static final class Metric {
        public final String label;
        public final String value;
        public final String unit;

        public Metric(String label, String value, String unit) {
            this.label = label;
            this.value = value;
            this.unit = unit;
        }
    }

    public static final class BenchmarkResult {
        public String name = "";
        public String category = "";
        public long timestampMs;
        public String conditions = "";
        public String note = "";
        public String error = "";
        public boolean success;
        public final List<Metric> metrics = new ArrayList<Metric>();
        public final List<Float> curve = new ArrayList<Float>();

        public String toText() {
            StringBuilder sb = new StringBuilder();
            sb.append(name).append("\n");
            if (!success && error != null && error.length() > 0) {
                sb.append("错误: ").append(error).append("\n");
            }
            for (Metric m : metrics) {
                sb.append("  ").append(m.label).append(": ").append(m.value);
                if (m.unit != null && m.unit.length() > 0) sb.append(" ").append(m.unit);
                sb.append("\n");
            }
            if (curve.size() >= 2) {
                sb.append("  每秒曲线: ");
                for (int i = 0; i < curve.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(String.format(Locale.US, "%.2f", curve.get(i)));
                }
                sb.append("\n");
            }
            if (note != null && note.length() > 0) sb.append("  说明: ").append(note).append("\n");
            if (conditions != null && conditions.length() > 0) sb.append("  条件: ").append(conditions).append("\n");
            return sb.toString();
        }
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
        return String.format(Locale.US, "%s %s · Android %s (API %d) · %d cores · 电池 %s · 热状态 %s · %s",
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
                Runtime.getRuntime().availableProcessors(), fmtTemp(r.batteryTemp),
                r.thermalLabel, time);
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
        final int n = Math.max(1, threads);
        final int seconds = Math.max(3, Math.min(120, durationSec));
        BenchmarkResult result = new BenchmarkResult();
        result.name = n == 1 ? "CPU 单核" : (sustained ? "CPU 持续（多核）" : "CPU 多核");
        result.category = "CPU";
        result.timestampMs = System.currentTimeMillis();
        result.conditions = conditions();
        result.note = "工作量单位=" + CPU_WORKLOAD + " 的迭代次数；结果与调度、温度、后台负载有关，仅在相同条件下横向比较。";
        if (listener != null) listener.onProgress("CPU 预热", "JIT 预热中");
        sink ^= cpuWorkChunk(200000L, 7L);
        final long endNs = System.nanoTime() + seconds * 1_000_000_000L;
        final AtomicLong totalUnits = new AtomicLong(0L);
        Thread[] workers = new Thread[n];
        for (int i = 0; i < n; i++) {
            final int id = i;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    long checksum = id * 31L + 1L;
                    long units = 0L;
                    while (!cancelled.get() && System.nanoTime() < endNs) {
                        checksum ^= cpuWorkChunk(CPU_CHUNK, checksum + units + id);
                        units += CPU_CHUNK;
                        if ((units & 0xFFFFL) == 0L) {
                            totalUnits.addAndGet(units);
                            units = 0L;
                        }
                    }
                    if (units > 0L) totalUnits.addAndGet(units);
                    sink ^= checksum;
                }
            }, "BenchCpu-" + i);
            t.setPriority(Thread.MAX_PRIORITY);
            workers[i] = t;
        }
        long startNs = System.nanoTime();
        for (Thread t : workers) t.start();
        long lastSampleNs = startNs;
        long lastSampleUnits = 0L;
        while (!cancelled.get() && System.nanoTime() < endNs) {
            try {
                Thread.sleep(100L);
            } catch (InterruptedException e) {
                break;
            }
            long now = System.nanoTime();
            if (now - lastSampleNs >= 1_000_000_000L) {
                long units = totalUnits.get();
                double dt = (now - lastSampleNs) / 1_000_000_000.0;
                float rate = (float) ((units - lastSampleUnits) / dt);
                result.curve.add(Float.valueOf(rate));
                lastSampleNs = now;
                lastSampleUnits = units;
                if (listener != null) {
                    listener.onProgress("CPU 测试中", String.format(Locale.US, "%d 线程 · 最近 %.1f 万单位/s",
                            n, rate / 10000.0));
                }
            }
        }
        boolean wasCancelled = cancelled.get();
        long finishNs = System.nanoTime();
        for (Thread t : workers) {
            try {
                t.join(2000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        long units = totalUnits.get();
        double elapsed = Math.max(0.001, (finishNs - startNs) / 1_000_000_000.0);
        double rate = units / elapsed;
        result.success = !wasCancelled;
        result.error = wasCancelled ? "已取消" : "";
        result.metrics.add(new Metric("线程数", String.valueOf(n), ""));
        result.metrics.add(new Metric("时长", String.format(Locale.US, "%.2f", elapsed), "s"));
        result.metrics.add(new Metric("总工作量", String.valueOf(units), "units"));
        result.metrics.add(new Metric("平均吞吐", String.format(Locale.US, "%.1f", rate), "units/s"));
        if (result.curve.size() >= 2) {
            float first = result.curve.get(0);
            float last = result.curve.get(result.curve.size() - 1);
            float min = first;
            float max = first;
            for (Float v : result.curve) {
                if (v < min) min = v;
                if (v > max) max = v;
            }
            result.metrics.add(new Metric("首秒吞吐", String.format(Locale.US, "%.1f", first), "units/s"));
            result.metrics.add(new Metric("末秒吞吐", String.format(Locale.US, "%.1f", last), "units/s"));
            result.metrics.add(new Metric("最低 / 最高", String.format(Locale.US, "%.1f / %.1f", min, max), "units/s"));
            if (first > 0f) {
                result.metrics.add(new Metric("末秒/首秒", String.format(Locale.US, "%.1f", last * 100.0 / first), "%"));
            }
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // ------------------------------------------------------------------ GPU

    public BenchmarkResult runGpuBenchmark(int durationSec, final Listener listener, AtomicBoolean cancelled) {
        final int seconds = Math.max(2, Math.min(60, durationSec));
        BenchmarkResult result = new BenchmarkResult();
        result.name = "GPU 渲染吞吐";
        result.category = "GPU";
        result.timestampMs = System.currentTimeMillis();
        result.conditions = conditions();
        result.note = "像素×循环/s = fps × 分辨率² × shader loops；使用 EGL pbuffer 离屏渲染，结果依赖 GPU 驱动与温控。";
        int[][] configs = new int[][]{{256, 64}, {512, 128}, {1024, 256}};
        boolean anySuccess = false;
        List<Float> sustainedCurve = null;
        try {
            for (int idx = 0; idx < configs.length; idx++) {
                if (cancelled.get()) break;
                final int size = configs[idx][0];
                final int loops = configs[idx][1];
                final boolean isLast = idx == configs.length - 1;
                if (listener != null) listener.onProgress("GPU 测试", size + "×" + size + " · " + loops + " loops");
                GpuBurner burner = new GpuBurner();
                LoadSettings settings = new LoadSettings(1, 100, size, loops, 0, 1, 0L, 1L);
                burner.configure(settings);
                burner.start();
                long waitStart = System.nanoTime();
                while (!cancelled.get() && !burner.isRunning()
                        && System.nanoTime() - waitStart < 5_000_000_000L) {
                    String state = burner.getState();
                    if (LoadModule.STATE_ERROR.equals(state) || LoadModule.STATE_UNAVAILABLE.equals(state)) break;
                    try {
                        Thread.sleep(50L);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                if (!burner.isRunning()) {
                    String err = burner.getError();
                    result.error = "GPU 初始化失败: " + (err == null || err.length() == 0 ? "超时或不可用" : err);
                    burner.stop();
                    break;
                }
                long startFrames = burner.getFrameCount();
                long startNs = System.nanoTime();
                long endNs = startNs + seconds * 1_000_000_000L;
                long lastSampleNs = startNs;
                long lastSampleFrames = startFrames;
                List<Float> curve = new ArrayList<Float>();
                while (!cancelled.get() && System.nanoTime() < endNs) {
                    try {
                        Thread.sleep(100L);
                    } catch (InterruptedException e) {
                        break;
                    }
                    long now = System.nanoTime();
                    if (now - lastSampleNs >= 1_000_000_000L) {
                        long frames = burner.getFrameCount();
                        double dt = (now - lastSampleNs) / 1_000_000_000.0;
                        float fps = (float) ((frames - lastSampleFrames) / dt);
                        curve.add(Float.valueOf(fps));
                        lastSampleNs = now;
                        lastSampleFrames = frames;
                        if (listener != null) {
                            listener.onProgress("GPU 测试中", size + "² · " + loops + " loops · "
                                    + String.format(Locale.US, "%.1f fps", fps));
                        }
                    }
                }
                boolean wasCancelled = cancelled.get();
                long endFrames = burner.getFrameCount();
                long endTimeNs = System.nanoTime();
                burner.stop();
                if (wasCancelled) {
                    result.error = "已取消";
                    break;
                }
                double elapsed = Math.max(0.001, (endTimeNs - startNs) / 1_000_000_000.0);
                long frames = Math.max(0L, endFrames - startFrames);
                double fps = frames / elapsed;
                double throughput = fps * (double) size * (double) size * (double) loops;
                result.metrics.add(new Metric(size + "×" + size + " / " + loops + " loops",
                        String.format(Locale.US, "%.1f fps · %.2f G/s", fps, throughput / 1_000_000_000.0),
                        "像素×循环/s"));
                if (isLast) sustainedCurve = curve;
                anySuccess = true;
            }
            if (sustainedCurve != null) result.curve.addAll(sustainedCurve);
            result.success = anySuccess && !cancelled.get();
            if (!anySuccess && result.error.length() == 0) {
                result.error = cancelled.get() ? "已取消" : "GPU 不可用";
            }
            if (result.curve.size() >= 2) {
                result.note += " 持续曲线为 1024×1024 / 256 loops 的每秒帧率。";
            }
        } catch (Throwable t) {
            result.success = false;
            result.error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // --------------------------------------------------------------- Memory

    public BenchmarkResult runMemoryBenchmark(final Listener listener, AtomicBoolean cancelled) {
        BenchmarkResult result = new BenchmarkResult();
        result.name = "内存带宽";
        result.category = "Memory";
        result.timestampMs = System.currentTimeMillis();
        result.conditions = conditions();
        int length = 16 * 1024 * 1024; // 64 MB
        long maxMem = Runtime.getRuntime().maxMemory();
        if (maxMem > 0L && maxMem < 160L * 1024L * 1024L) length = 8 * 1024 * 1024;
        final int len = length;
        final int[] array = new int[len];
        if (listener != null) listener.onProgress("内存测试", "分配 " + (len * 4L / 1048576L) + " MB");
        try {
            // Warm-up
            for (int i = 0; i < len; i += 4096) array[i] = i;
            long t0 = System.nanoTime();
            for (int i = 0; i < len; i++) {
                array[i] = i * 1664525 + 1013904223;
            }
            long t1 = System.nanoTime();
            long sum = 0L;
            for (int i = 0; i < len; i++) {
                sum += array[i];
            }
            long t2 = System.nanoTime();
            sink ^= sum;
            final int mask = len - 1;
            int x = 0x1234567;
            final int randomOps = 2_000_000;
            long t3 = System.nanoTime();
            for (int i = 0; i < randomOps; i++) {
                x ^= (x << 13);
                x ^= (x >>> 17);
                x ^= (x << 5);
                int idx = x & mask;
                int old = array[idx];
                array[idx] = old ^ 0x5A5A5A5A;
                sum += old;
                if ((i & 0x3FFFF) == 0 && cancelled.get()) break;
            }
            long t4 = System.nanoTime();
            sink ^= sum;
            double bytes = len * 4.0;
            double writeBw = bytes / Math.max(1e-9, (t1 - t0) / 1_000_000_000.0) / 1_000_000_000.0;
            double readBw = bytes / Math.max(1e-9, (t2 - t1) / 1_000_000_000.0) / 1_000_000_000.0;
            double iops = randomOps / Math.max(1e-9, (t4 - t3) / 1_000_000_000.0);
            result.metrics.add(new Metric("缓冲区", String.valueOf(len * 4L / 1048576L), "MB"));
            result.metrics.add(new Metric("顺序写带宽", String.format(Locale.US, "%.2f", writeBw), "GB/s"));
            result.metrics.add(new Metric("顺序读带宽", String.format(Locale.US, "%.2f", readBw), "GB/s"));
            result.metrics.add(new Metric("随机读改写", String.format(Locale.US, "%.2f", iops / 1_000_000.0), "M ops/s"));
            result.note = "单线程 Java int[] 64MB（低内存设备 32MB），随机访问 200 万次；结果受 JIT/GC 影响。";
            result.success = !cancelled.get();
            result.error = cancelled.get() ? "已取消" : "";
        } catch (Throwable t) {
            result.success = false;
            result.error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    // -------------------------------------------------------------- Storage

    public BenchmarkResult runStorageBenchmark(long sizeMb, final Listener listener, AtomicBoolean cancelled) {
        final long sizeBytes = Math.max(16L, Math.min(512L, sizeMb)) * 1024L * 1024L;
        BenchmarkResult result = new BenchmarkResult();
        result.name = "存储 IO（应用 cacheDir）";
        result.category = "Storage";
        result.timestampMs = System.currentTimeMillis();
        result.conditions = conditions();
        result.note = "顺序 1MB 缓冲；随机 4KB 块，写测试包含 fsync；结果受文件系统、剩余空间与压缩影响。";
        File file = new File(context.getCacheDir(), "heatup_bench.tmp");
        RandomAccessFile raf = null;
        try {
            long usable = context.getCacheDir().getUsableSpace();
            if (usable > 0L && usable < sizeBytes + 64L * 1024L * 1024L) {
                result.error = "可用空间不足: " + (usable / 1048576L) + " MB";
                if (listener != null) listener.onResult(result);
                return result;
            }
            if (listener != null) listener.onProgress("存储测试", "顺序写 " + (sizeBytes / 1048576L) + " MB");
            byte[] block = new byte[1024 * 1024];
            for (int i = 0; i < block.length; i++) block[i] = (byte) (i * 31 + 7);
            FileOutputStream out = new FileOutputStream(file);
            long t0 = System.nanoTime();
            long written = 0L;
            while (written < sizeBytes) {
                int len = (int) Math.min(block.length, sizeBytes - written);
                out.write(block, 0, len);
                written += len;
                if (cancelled.get()) break;
            }
            out.flush();
            out.getFD().sync();
            long t1 = System.nanoTime();
            out.close();
            if (cancelled.get()) {
                result.error = "已取消";
                if (listener != null) listener.onResult(result);
                return result;
            }
            if (listener != null) listener.onProgress("存储测试", "顺序读");
            FileInputStream in = new FileInputStream(file);
            byte[] readBuf = new byte[1024 * 1024];
            long readTotal = 0L;
            long checksum = 0L;
            long t2 = System.nanoTime();
            int n;
            while ((n = in.read(readBuf)) > 0) {
                readTotal += n;
                for (int i = 0; i < n; i += 4096) checksum += readBuf[i];
                if (cancelled.get()) break;
            }
            long t3 = System.nanoTime();
            in.close();
            sink ^= checksum;
            if (cancelled.get()) {
                result.error = "已取消";
                if (listener != null) listener.onResult(result);
                return result;
            }
            if (listener != null) listener.onProgress("存储测试", "随机 4KB 写 / 读");
            raf = new RandomAccessFile(file, "rw");
            int randomOps = 2000;
            int blockSize = 4096;
            long maxOffset = Math.max(0L, sizeBytes - blockSize);
            int x = 0x13579B;
            long t4 = System.nanoTime();
            for (int i = 0; i < randomOps; i++) {
                x ^= (x << 13);
                x ^= (x >>> 17);
                x ^= (x << 5);
                long offset = (Math.abs((long) x) * 4096L) % Math.max(4096L, maxOffset);
                offset = (offset / blockSize) * blockSize;
                raf.seek(offset);
                raf.write(block, 0, blockSize);
                if ((i & 255) == 0 && cancelled.get()) break;
            }
            raf.getFD().sync();
            long t5 = System.nanoTime();
            if (cancelled.get()) {
                result.error = "已取消";
                if (listener != null) listener.onResult(result);
                return result;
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
                if ((i & 255) == 0 && cancelled.get()) break;
            }
            long t7 = System.nanoTime();
            sink ^= checksum;
            double seqW = (written / 1048576.0) / Math.max(1e-9, (t1 - t0) / 1e9);
            double seqR = (readTotal / 1048576.0) / Math.max(1e-9, (t3 - t2) / 1e9);
            double randW = randomOps / Math.max(1e-9, (t5 - t4) / 1e9);
            double randR = randomOps / Math.max(1e-9, (t7 - t6) / 1e9);
            result.metrics.add(new Metric("测试文件", String.valueOf(sizeBytes / 1048576L), "MB"));
            result.metrics.add(new Metric("顺序写（含 fsync）", String.format(Locale.US, "%.1f", seqW), "MB/s"));
            result.metrics.add(new Metric("顺序读", String.format(Locale.US, "%.1f", seqR), "MB/s"));
            result.metrics.add(new Metric("随机 4KB 写 IOPS", String.format(Locale.US, "%.0f", randW), "IOPS"));
            result.metrics.add(new Metric("随机 4KB 读 IOPS", String.format(Locale.US, "%.0f", randR), "IOPS"));
            result.note += " 路径: " + file.getAbsolutePath();
            result.success = !cancelled.get();
            result.error = cancelled.get() ? "已取消" : "";
        } catch (Throwable t) {
            result.success = false;
            result.error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Throwable ignored) {
                }
            }
            try {
                if (file.exists() && !file.delete()) {
                    result.note += " 临时文件删除失败: " + file.getAbsolutePath();
                }
            } catch (Throwable ignored) {
            }
        }
        if (listener != null) listener.onResult(result);
        return result;
    }

    private static String fmtTemp(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "N/A";
        return String.format(Locale.US, "%.1f°C", value);
    }
}
