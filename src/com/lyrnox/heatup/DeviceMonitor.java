package com.lyrnox.heatup;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only device sampler. Every metric carries its source; unavailable
 * values are NaN/-1 instead of fabricated placeholders.
 */
public final class DeviceMonitor {
    public static final class CoreMetric {
        public int id;
        public boolean online;
        public long curFreqKHz = -1L;
        public long maxFreqKHz = -1L;
        public String governor = "N/A";
        public float utilPercent = Float.NaN;
        public String sourceFreq = "N/A";
        public String sourceUtil = "N/A";
        public String freqError = "";
        public String utilError = "";
    }

    public static final class ClusterMetric {
        public String name = "";
        public String cpus = "";
        public String governor = "N/A";
        public long curFreqKHz = -1L;
        public long maxFreqKHz = -1L;
        public String source = "N/A";
        public String freqError = "";
        public String governorError = "";
    }

    public static final class CpuMetric {
        public final List<CoreMetric> cores = new ArrayList<CoreMetric>();
        public final List<ClusterMetric> clusters = new ArrayList<ClusterMetric>();
        public float avgUtilPercent = Float.NaN;
        public String sourceUtil = "N/A";
    }

    public static final class GpuMetric {
        public boolean available;
        public String model = "N/A";
        public long curFreqHz = -1L;
        public long maxFreqHz = -1L;
        public float utilPercent = Float.NaN;
        public float tempC = Float.NaN;
        public String governor = "N/A";
        public String state = "N/A";
        public String sourceFreq = "N/A";
        public String sourceUtil = "N/A";
        public String sourceTemp = "N/A";
        public String sourceGovernor = "N/A";
        public String modelError = "";
        public String freqError = "";
        public String utilError = "";
        public String tempError = "";
        public String governorError = "";
    }

    public static final class BatteryMetric {
        public float tempC = Float.NaN;
        public float voltageV = Float.NaN;
        public float currentA = Float.NaN;
        public float powerW = Float.NaN;
        public double energyWh = 0.0;
        public String currentUnit = "N/A";
        public String currentSign = "N/A";
        public int levelPercent = -1;
        public String status = "N/A";
        public String plugged = "N/A";
        public String sourceTemp = "N/A";
        public String sourceVoltage = "N/A";
        public String sourceCurrent = "N/A";
        public String sourcePower = "N/A";
        public String sourceLevel = "N/A";
        public String sourceEnergy = "N/A";
        public String tempError = "";
        public String voltageError = "";
        public String currentError = "";
        public String powerError = "";
        public String levelError = "";
    }

    public static final class SystemMetric {
        public long memTotalKb = -1L;
        public long memAvailableKb = -1L;
        public long memUsedKb = -1L;
        public long swapTotalKb = -1L;
        public long swapFreeKb = -1L;
        public int thermalStatus = -1;
        public String thermalLabel = "N/A";
        public String thermalSource = "N/A";
        public int thermalZoneCount = 0;
        public int thermalZoneValid = 0;
        public int throttleEvents = 0;
        public String lastThrottleEvent = "N/A";
        public long uptimeMs = -1L;
        public double load1 = Double.NaN;
        public double load5 = Double.NaN;
        public double load15 = Double.NaN;
        public String sourceMem = "/proc/meminfo";
        public String sourceUptime = "SystemClock.elapsedRealtime";
        public String sourceLoad = "/proc/loadavg";
        public String memError = "";
        public String loadError = "";
        public String thermalError = "";
    }

    public static final class Snapshot {
        public long timestampMs;
        public long sampleIntervalMs;
        public boolean rootAssistAvailable;
        public int rootFilesRead;
        public CpuMetric cpu = new CpuMetric();
        public GpuMetric gpu = new GpuMetric();
        public BatteryMetric battery = new BatteryMetric();
        public SystemMetric system = new SystemMetric();
        public ThermalMonitor.Reading thermal;
    }

    private final Context context;
    private final DeviceInspector inspector;
    private final ThermalMonitor thermalMonitor;
    private final RootFileReader rootReader;
    private final String[] rootPaths;
    private final File cpuStatFile = new File("/proc/stat");
    private final File batteryDir = new File("/sys/class/power_supply/battery");

    private Map<Integer, long[]> prevCpuStat = new HashMap<Integer, long[]>();
    private long[] prevAggregateStat;
    private long lastSampleNs;
    private float prevPowerW = Float.NaN;
    private long prevPowerNs;
    private boolean wasThrottled;
    private String lastProcStatError = "";
    private boolean lastProcStatFromRoot;

    public DeviceMonitor(Context context) {
        this.context = context.getApplicationContext();
        RootController.resetRootCache();
        this.inspector = DeviceInspector.inspect();
        this.thermalMonitor = new ThermalMonitor(this.context);
        this.rootReader = new RootFileReader(this.context);
        List<String> paths = new ArrayList<String>();
        paths.add("/proc/stat");
        paths.add("/proc/loadavg");
        paths.add("/proc/meminfo");
        paths.add(batteryDir.getAbsolutePath() + "/current_now");
        paths.add(batteryDir.getAbsolutePath() + "/voltage_now");
        paths.add(batteryDir.getAbsolutePath() + "/temp");
        DeviceInspector.GpuNodes gpu = inspector.gpu;
        if (gpu != null) {
            addPath(paths, gpu.freqPath);
            addPath(paths, gpu.maxFreqPath);
            addPath(paths, gpu.utilPath);
            addPath(paths, gpu.tempPath);
            addPath(paths, gpu.governorPath);
            addPath(paths, gpu.modelPath);
        }
        this.rootPaths = paths.toArray(new String[paths.size()]);
    }

    public DeviceInspector getInspector() {
        return inspector;
    }

    public synchronized Snapshot sample() {
        long nowNs = System.nanoTime();
        Snapshot snapshot = new Snapshot();
        snapshot.timestampMs = System.currentTimeMillis();
        snapshot.sampleIntervalMs = lastSampleNs == 0L ? 0L : (nowNs - lastSampleNs) / 1_000_000L;
        lastSampleNs = nowNs;
        Map<String, String> rootData = rootReader.readFiles(rootPaths, 3000);
        snapshot.rootAssistAvailable = rootReader.isAvailable();
        snapshot.rootFilesRead = rootData.size();
        snapshot.thermal = thermalMonitor.read();
        sampleCpu(snapshot, rootData);
        sampleGpu(snapshot, rootData);
        sampleBattery(snapshot, nowNs, rootData);
        sampleSystem(snapshot, nowNs, rootData);
        return snapshot;
    }

    private static void addPath(List<String> paths, String path) {
        if (path != null && path.length() > 0 && !paths.contains(path)) paths.add(path);
    }

    private static String rootText(Map<String, String> data, String path) {
        if (data == null || path == null) return null;
        String value = data.get(path);
        if (value == null) return null;
        value = value.trim();
        return value.length() == 0 ? null : value;
    }

    private static String rootTextFull(Map<String, String> data, String path) {
        if (data == null || path == null) return null;
        String value = data.get(path);
        if (value == null || value.trim().length() == 0) return null;
        return value;
    }

    private static long parseLongText(String text) {
        if (text == null) return -1L;
        try {
            return Long.parseLong(text.trim());
        } catch (Throwable ignored) {
            return -1L;
        }
    }

    private static float parseFloatText(String text) {
        if (text == null) return Float.NaN;
        String cleaned = text.replace("%", "").trim();
        String[] parts = cleaned.split("\\s+");
        if (parts.length == 0) return Float.NaN;
        try {
            float value = Float.parseFloat(parts[0]);
            return (Float.isNaN(value) || Float.isInfinite(value)) ? Float.NaN : value;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    private void sampleCpu(Snapshot snapshot, Map<String, String> rootData) {
        Map<Integer, long[]> current = readProcStat(rootData);
        String rootSuffix = lastProcStatFromRoot ? " (root)" : "";
        long[] aggregate = current.get(Integer.valueOf(-1));
        if (aggregate != null && prevAggregateStat != null) {
            long dt = aggregate[0] - prevAggregateStat[0];
            long di = aggregate[1] - prevAggregateStat[1];
            if (dt > 0L) {
                snapshot.cpu.avgUtilPercent = clampPercent((dt - di) * 100f / dt);
                snapshot.cpu.sourceUtil = "/proc/stat delta" + rootSuffix;
            } else {
                snapshot.cpu.sourceUtil = "N/A (/proc/stat 计数未变化)";
            }
        } else if (aggregate == null) {
            snapshot.cpu.sourceUtil = "N/A (" + (lastProcStatError.length() > 0
                    ? lastProcStatError : "/proc/stat 无数据") + ")";
        } else {
            snapshot.cpu.sourceUtil = "N/A (首次采样，等待下一次差值)";
        }
        prevAggregateStat = aggregate;

        int cores = inspector.cores;
        for (int i = 0; i < cores; i++) {
            CoreMetric core = new CoreMetric();
            core.id = i;
            File cpuDir = new File("/sys/devices/system/cpu/cpu" + i);
            core.online = readOnline(cpuDir, i);
            File curFile = new File(cpuDir, "cpufreq/scaling_cur_freq");
            File maxFile = new File(cpuDir, "cpufreq/cpuinfo_max_freq");
            File govFile = new File(cpuDir, "cpufreq/scaling_governor");
            DeviceInspector.CpuPolicy policy = inspector.findPolicyForCpu(i);
            DeviceInspector.LongResult curResult = DeviceInspector.readLongResult(curFile);
            long cur = curResult.value;
            if (cur <= 0L && policy != null) {
                File fallback = new File(policy.dirPath, "scaling_cur_freq");
                DeviceInspector.LongResult fallbackResult = DeviceInspector.readLongResult(fallback);
                cur = fallbackResult.value;
                core.sourceFreq = "sysfs:" + policy.dirPath + "/scaling_cur_freq";
                if (cur <= 0L) {
                    core.freqError = fallbackResult.error.length() > 0
                            ? fallbackResult.error : "无效频率值";
                }
            } else if (cur > 0L) {
                core.sourceFreq = "sysfs:" + curFile.getAbsolutePath();
            } else {
                core.freqError = curResult.error.length() > 0 ? curResult.error : "无效频率值";
            }
            core.curFreqKHz = cur;
            DeviceInspector.LongResult maxResult = DeviceInspector.readLongResult(maxFile);
            long max = maxResult.value;
            if (max <= 0L && policy != null) max = policy.maxFreqKHz;
            core.maxFreqKHz = max;
            DeviceInspector.TextResult govResult = DeviceInspector.readTextResult(govFile);
            String gov = govResult.text;
            if (gov.length() == 0 && policy != null) gov = policy.governor;
            if (gov.length() > 0) core.governor = gov;
            long[] stat = current.get(Integer.valueOf(i));
            long[] prev = prevCpuStat.get(Integer.valueOf(i));
            if (stat != null && prev != null) {
                long dt = stat[0] - prev[0];
                long di = stat[1] - prev[1];
                if (dt > 0L) {
                    core.utilPercent = clampPercent((dt - di) * 100f / dt);
                    core.sourceUtil = "/proc/stat cpu" + i + " delta" + rootSuffix;
                } else {
                    core.utilError = "/proc/stat cpu" + i + " 计数未变化";
                    core.sourceUtil = "N/A (" + core.utilError + ")";
                }
            } else if (stat == null) {
                core.utilError = lastProcStatError.length() > 0
                        ? lastProcStatError : "/proc/stat 缺少 cpu" + i;
                core.sourceUtil = "N/A (" + core.utilError + ")";
            } else {
                core.utilError = "首次采样，等待下一次差值";
                core.sourceUtil = "N/A (" + core.utilError + ")";
            }
            snapshot.cpu.cores.add(core);
        }
        prevCpuStat = current;

        for (DeviceInspector.CpuPolicy policy : inspector.cpuPolicies) {
            ClusterMetric cluster = new ClusterMetric();
            cluster.name = policy.name;
            StringBuilder cpus = new StringBuilder();
            for (int i = 0; i < policy.cpus.size(); i++) {
                if (i > 0) cpus.append(",");
                cpus.append(policy.cpus.get(i));
            }
            cluster.cpus = cpus.toString();
            File dir = new File(policy.dirPath);
            DeviceInspector.TextResult govResult =
                    DeviceInspector.readTextResult(new File(dir, "scaling_governor"));
            String gov = govResult.text;
            if (gov.length() == 0) {
                gov = policy.governor;
                if (gov.length() == 0) cluster.governorError = govResult.error;
            }
            cluster.governor = gov.length() == 0 ? "N/A" : gov;
            DeviceInspector.LongResult curResult =
                    DeviceInspector.readLongResult(new File(dir, "scaling_cur_freq"));
            cluster.curFreqKHz = curResult.value;
            if (cluster.curFreqKHz <= 0L) {
                cluster.freqError = curResult.error.length() > 0 ? curResult.error : "无效频率值";
            }
            DeviceInspector.LongResult maxResult =
                    DeviceInspector.readLongResult(new File(dir, "scaling_max_freq"));
            cluster.maxFreqKHz = maxResult.value;
            if (cluster.maxFreqKHz <= 0L) cluster.maxFreqKHz = policy.maxFreqKHz;
            cluster.source = "sysfs:" + policy.dirPath;
            snapshot.cpu.clusters.add(cluster);
        }
    }

    private void sampleGpu(Snapshot snapshot, Map<String, String> rootData) {
        DeviceInspector.GpuNodes nodes = inspector.gpu;
        GpuMetric gpu = snapshot.gpu;
        if (nodes == null || !nodes.isAvailable()) {
            gpu.available = false;
            gpu.state = "N/A（未发现 GPU 节点）";
            return;
        }
        gpu.available = true;
        if (nodes.modelPath != null && nodes.modelPath.length() > 0) {
            DeviceInspector.TextResult modelResult =
                    DeviceInspector.readTextResult(new File(nodes.modelPath));
            if (modelResult.text.length() > 0) gpu.model = modelResult.text;
            else {
                String rootModel = rootText(rootData, nodes.modelPath);
                if (rootModel != null) {
                    gpu.model = rootModel;
                } else {
                    gpu.modelError = modelResult.error;
                }
            }
        }
        if (nodes.freqPath != null && nodes.freqPath.length() > 0) {
            DeviceInspector.LongResult freqResult =
                    DeviceInspector.readLongResult(new File(nodes.freqPath));
            long raw = freqResult.value;
            boolean fromRoot = false;
            if (raw <= 0L) {
                String rootFreq = rootText(rootData, nodes.freqPath);
                if (rootFreq != null) {
                    raw = parseLongText(rootFreq);
                    fromRoot = raw > 0L;
                }
            }
            if (raw > 0L) {
                gpu.curFreqHz = nodes.kgsl || raw >= 10_000_000L ? raw : raw * 1000L;
                gpu.sourceFreq = "sysfs:" + nodes.freqPath + (fromRoot ? " (root)" : "");
                gpu.freqError = "";
            } else {
                gpu.freqError = freqResult.error.length() > 0 ? freqResult.error : "无效频率值";
                gpu.sourceFreq = "N/A (" + gpu.freqError + ")";
            }
        }
        if (nodes.maxFreqPath != null && nodes.maxFreqPath.length() > 0) {
            DeviceInspector.LongResult maxResult =
                    DeviceInspector.readLongResult(new File(nodes.maxFreqPath));
            long raw = maxResult.value;
            if (raw <= 0L) {
                String rootMax = rootText(rootData, nodes.maxFreqPath);
                if (rootMax != null) raw = parseLongText(rootMax);
            }
            if (raw > 0L) {
                gpu.maxFreqHz = nodes.kgsl || raw >= 10_000_000L ? raw : raw * 1000L;
            }
        }
        if (nodes.utilPath != null && nodes.utilPath.length() > 0) {
            DeviceInspector.FloatResult utilResult =
                    DeviceInspector.readFloatResult(new File(nodes.utilPath));
            float raw = utilResult.value;
            boolean fromRoot = false;
            if (Float.isNaN(raw)) {
                String rootUtil = rootText(rootData, nodes.utilPath);
                if (rootUtil != null) {
                    float parsed = parseFloatText(rootUtil);
                    if (!Float.isNaN(parsed)) {
                        raw = parsed;
                        fromRoot = true;
                    }
                }
            }
            if (!Float.isNaN(raw) && raw >= 0f && raw <= 100f) {
                gpu.utilPercent = raw;
                gpu.sourceUtil = "sysfs:" + nodes.utilPath + (fromRoot ? " (root)" : "");
                gpu.utilError = "";
            } else {
                gpu.utilError = utilResult.error.length() > 0
                        ? utilResult.error : "利用率超出 0-100: " + raw;
                gpu.sourceUtil = "N/A (" + gpu.utilError + ")";
            }
        }
        if (nodes.tempPath != null && nodes.tempPath.length() > 0) {
            DeviceInspector.FloatResult tempResult =
                    DeviceInspector.readFloatResult(new File(nodes.tempPath));
            float raw = tempResult.value;
            boolean fromRoot = false;
            if (Float.isNaN(raw)) {
                String rootTemp = rootText(rootData, nodes.tempPath);
                if (rootTemp != null) {
                    float parsed = parseFloatText(rootTemp);
                    if (!Float.isNaN(parsed)) {
                        raw = parsed;
                        fromRoot = true;
                    }
                }
            }
            float temp = ThermalClassifier.normalizeThermalC(raw);
            if (!Float.isNaN(temp)) {
                gpu.tempC = temp;
                gpu.sourceTemp = "sysfs:" + nodes.tempPath + (fromRoot ? " (root)" : "");
                gpu.tempError = "";
            } else {
                gpu.tempError = tempResult.error.length() > 0
                        ? tempResult.error : "无效温度值 raw=" + raw;
            }
        }
        if (Float.isNaN(gpu.tempC) && snapshot.thermal != null
                && !Float.isNaN(snapshot.thermal.gpuTemp)) {
            gpu.tempC = snapshot.thermal.gpuTemp;
            gpu.sourceTemp = snapshot.thermal.gpuTempSource;
            if (gpu.tempError.length() > 0) {
                gpu.tempError = "KGSL " + gpu.tempError + "；回退热区";
            }
        } else if (Float.isNaN(gpu.tempC) && gpu.tempError.length() > 0) {
            gpu.sourceTemp = "N/A (" + gpu.tempError + ")";
        }
        if (nodes.governorPath != null && nodes.governorPath.length() > 0) {
            DeviceInspector.TextResult govResult =
                    DeviceInspector.readTextResult(new File(nodes.governorPath));
            if (govResult.text.length() > 0) {
                gpu.governor = govResult.text;
                gpu.sourceGovernor = "sysfs:" + nodes.governorPath;
                gpu.governorError = "";
            } else {
                String rootGov = rootText(rootData, nodes.governorPath);
                if (rootGov != null) {
                    gpu.governor = rootGov;
                    gpu.sourceGovernor = "sysfs:" + nodes.governorPath + " (root)";
                    gpu.governorError = "";
                } else {
                    gpu.governorError = govResult.error;
                }
            }
        } else {
            gpu.governorError = "未发现 governor 节点";
        }
        int okCount = 0;
        if (gpu.curFreqHz > 0L) okCount++;
        if (!Float.isNaN(gpu.utilPercent)) okCount++;
        if (!Float.isNaN(gpu.tempC)) okCount++;
        if (!"N/A".equals(gpu.model)) okCount++;
        if (!"N/A".equals(gpu.governor)) okCount++;
        if (okCount == 0) {
            String reason = gpu.freqError.length() > 0 ? gpu.freqError : gpu.utilError;
            if (reason.length() == 0) reason = gpu.tempError;
            gpu.state = reason.length() > 0 ? "不可读（" + reason + "）" : "不可读";
        } else if (gpu.curFreqHz > 0L && !Float.isNaN(gpu.utilPercent)) {
            gpu.state = "可读取";
        } else {
            gpu.state = "部分可读";
        }
    }

    private void sampleBattery(Snapshot snapshot, long nowNs, Map<String, String> rootData) {
        BatteryMetric b = snapshot.battery;
        ThermalMonitor.Reading thermal = snapshot.thermal;
        if (thermal != null) {
            b.tempC = thermal.batteryTemp;
            b.sourceTemp = thermal.batterySource;
            if (Float.isNaN(b.tempC)) {
                b.tempError = thermal.batteryReason;
                if (!"N/A".equals(b.sourceTemp) && b.sourceTemp.length() > 0) {
                    b.sourceTemp = b.sourceTemp + " · " + b.tempError;
                }
            }
        }
        if (Float.isNaN(b.tempC)) {
            String batteryTempPath = batteryDir.getAbsolutePath() + "/temp";
            String rootTemp = rootText(rootData, batteryTempPath);
            if (rootTemp != null) {
                float rawTemp = parseFloatText(rootTemp);
                float normalized = ThermalClassifier.normalizeBatterySysfsC(rawTemp);
                if (!Float.isNaN(normalized)) {
                    b.tempC = normalized;
                    b.sourceTemp = "sysfs:" + batteryTempPath + " (root)";
                    b.tempError = "";
                }
            }
        }
        Intent batteryIntent = null;
        try {
            batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable t) {
            b.levelError = "BatteryManager 读取失败: " + t.getClass().getSimpleName();
        }
        if (batteryIntent != null) {
            int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) {
                b.levelPercent = Math.round(level * 100f / scale);
                b.sourceLevel = "BatteryManager.EXTRA_LEVEL/EXTRA_SCALE";
            } else {
                b.levelError = "BatteryManager 电量无效";
            }
            b.status = statusLabel(batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1));
            b.plugged = pluggedLabel(batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));
        } else if (b.levelError.length() == 0) {
            b.levelError = "BatteryManager 无数据";
        }
        DeviceInspector.LongResult voltageResult =
                DeviceInspector.readLongResult(new File(batteryDir, "voltage_now"));
        long voltageRaw = voltageResult.value;
        boolean voltageFromRoot = false;
        if (voltageRaw < 2_500_000L || voltageRaw > 5_500_000L) {
            String rootVoltage = rootText(rootData, batteryDir.getAbsolutePath() + "/voltage_now");
            if (rootVoltage != null) {
                long parsed = parseLongText(rootVoltage);
                if (parsed >= 2_500_000L && parsed <= 5_500_000L) {
                    voltageRaw = parsed;
                    voltageFromRoot = true;
                }
            }
        }
        if (voltageRaw >= 2_500_000L && voltageRaw <= 5_500_000L) {
            b.voltageV = voltageRaw / 1_000_000f;
            b.sourceVoltage = "sysfs:" + batteryDir.getAbsolutePath() + "/voltage_now (uV)"
                    + (voltageFromRoot ? " (root)" : "");
            b.voltageError = "";
        } else {
            b.voltageError = voltageResult.error.length() > 0
                    ? voltageResult.error : "电压超出范围 raw=" + voltageRaw;
        }
        if (Float.isNaN(b.voltageV) && batteryIntent != null) {
            int mv = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            if (mv > 2500 && mv < 5500) {
                b.voltageV = mv / 1000f;
                b.sourceVoltage = "BatteryManager.EXTRA_VOLTAGE (mV)";
                b.voltageError = "";
            }
        }
        if (Float.isNaN(b.voltageV)) {
            if (b.voltageError.length() == 0) b.voltageError = "无可用电压源";
            b.sourceVoltage = "N/A (" + b.voltageError + ")";
        }
        DeviceInspector.FloatResult currentResult =
                DeviceInspector.readFloatResult(new File(batteryDir, "current_now"));
        float currentRaw = currentResult.value;
        boolean currentFromRoot = false;
        if (Float.isNaN(currentRaw)) {
            String rootCurrent = rootText(rootData, batteryDir.getAbsolutePath() + "/current_now");
            if (rootCurrent != null) {
                float parsed = parseFloatText(rootCurrent);
                if (!Float.isNaN(parsed)) {
                    currentRaw = parsed;
                    currentFromRoot = true;
                }
            }
        }
        if (!Float.isNaN(currentRaw)) {
            b.currentUnit = ThermalClassifier.currentUnit(currentRaw);
            b.currentA = ThermalClassifier.normalizeCurrentA(currentRaw);
            if (!Float.isNaN(b.currentA)) {
                b.currentSign = b.currentA > 0f ? "正：流入电池" : (b.currentA < 0f ? "负：流出电池" : "零");
                b.sourceCurrent = "sysfs:" + batteryDir.getAbsolutePath() + "/current_now (unit inferred "
                        + b.currentUnit + ", raw=" + currentRaw + ")"
                        + (currentFromRoot ? " (root)" : "");
                b.currentError = "";
            } else {
                b.currentError = "换算后超出范围 raw=" + currentRaw;
                b.sourceCurrent = "N/A (" + b.currentError + ")";
            }
        } else {
            b.currentError = currentResult.error.length() > 0
                    ? currentResult.error : "电流无效";
            b.sourceCurrent = "N/A (" + b.currentError + ")";
        }
        if (!Float.isNaN(b.voltageV) && !Float.isNaN(b.currentA)) {
            b.powerW = b.voltageV * b.currentA;
            b.sourcePower = "P = U × I (signed net battery power)";
        } else {
            b.powerError = "缺少" + (Float.isNaN(b.voltageV) ? "电压" : "")
                    + (Float.isNaN(b.currentA) ? (Float.isNaN(b.voltageV) ? "和电流" : "电流") : "");
            b.sourcePower = "N/A (" + b.powerError + ")";
        }
        b.energyWh = energyWhAccumulate(b.powerW, nowNs);
        b.sourceEnergy = Double.isNaN(b.energyWh)
                ? "N/A（无有效功率样本）"
                : "功率对时间积分（带符号，正=流入电池）";
    }

    private double energyWhAccumulate(float powerW, long nowNs) {
        if (Float.isNaN(powerW)) {
            prevPowerW = Float.NaN;
            prevPowerNs = 0L;
            return energyWh;
        }
        if (Double.isNaN(energyWh)) energyWh = 0.0;
        if (prevPowerNs > 0L && !Float.isNaN(prevPowerW) && nowNs > prevPowerNs) {
            double hours = (nowNs - prevPowerNs) / 3_600_000_000_000.0;
            energyWh += ((prevPowerW + powerW) * 0.5) * hours;
        }
        prevPowerW = powerW;
        prevPowerNs = nowNs;
        return energyWh;
    }

    private double energyWh = Double.NaN;

    private void sampleSystem(Snapshot snapshot, long nowNs, Map<String, String> rootData) {
        SystemMetric sys = snapshot.system;
        ThermalMonitor.Reading thermal = snapshot.thermal;
        if (thermal != null) {
            sys.thermalStatus = thermal.thermalStatus;
            sys.thermalLabel = thermal.thermalLabel;
            sys.thermalSource = thermal.thermalSource;
            if (thermal.thermalStatus < 0) {
                sys.thermalError = "Thermal API 不可用";
            }
            sys.thermalZoneCount = thermal.sensors.size();
            for (ThermalSensor sensor : thermal.sensors) {
                if (sensor.isValid()) sys.thermalZoneValid++;
            }
        }
        readMemInfo(sys);
        if (sys.memError.length() > 0) {
            String rootMem = rootTextFull(rootData, "/proc/meminfo");
            if (rootMem != null) {
                SystemMetric parsed = new SystemMetric();
                String[] lines = rootMem.split("\\r?\\n");
                for (String line : lines) parseMemInfoLine(line, parsed);
                if (parsed.memTotalKb > 0L && parsed.memAvailableKb >= 0L) {
                    sys.memTotalKb = parsed.memTotalKb;
                    sys.memAvailableKb = parsed.memAvailableKb;
                    sys.memUsedKb = Math.max(0L, sys.memTotalKb - sys.memAvailableKb);
                    sys.swapTotalKb = parsed.swapTotalKb;
                    sys.swapFreeKb = parsed.swapFreeKb;
                    sys.memError = "";
                    sys.sourceMem = "/proc/meminfo (root)";
                }
            }
        }
        if (sys.memError.length() > 0) {
            sys.sourceMem = "N/A (" + sys.memError + ")";
        }
        sys.uptimeMs = SystemClock.elapsedRealtime();
        DeviceInspector.TextResult loadResult =
                DeviceInspector.readTextResult(new File("/proc/loadavg"));
        String load = loadResult.text;
        boolean loadFromRoot = false;
        if (load.length() == 0) {
            String rootLoad = rootText(rootData, "/proc/loadavg");
            if (rootLoad != null) {
                load = rootLoad;
                loadFromRoot = true;
            }
        }
        if (load.length() > 0) {
            String[] parts = load.split("\\s+");
            if (parts.length >= 3) {
                try {
                    sys.load1 = Double.parseDouble(parts[0]);
                    sys.load5 = Double.parseDouble(parts[1]);
                    sys.load15 = Double.parseDouble(parts[2]);
                    sys.loadError = "";
                    if (loadFromRoot) sys.sourceLoad = "/proc/loadavg (root)";
                } catch (Throwable ignored) {
                    sys.loadError = "解析失败: " + load;
                }
            } else {
                sys.loadError = "格式异常: " + load;
            }
        } else {
            sys.loadError = loadResult.error.length() > 0 ? loadResult.error : "无数据";
        }
        if (sys.loadError.length() > 0) {
            sys.sourceLoad = "N/A (" + sys.loadError + ")";
        }
        boolean thermalThrottled = thermal != null && thermal.thermalStatus >= 2;
        boolean cpuCapped = false;
        for (DeviceInspector.CpuPolicy policy : inspector.cpuPolicies) {
            long currentMax = DeviceInspector.readLong(new File(policy.dirPath, "scaling_max_freq"));
            if (currentMax > 0L && policy.maxFreqKHz > 0L && currentMax < policy.maxFreqKHz) {
                cpuCapped = true;
            }
        }
        boolean throttled = thermalThrottled || cpuCapped;
        if (throttled && !wasThrottled) {
            sys.throttleEvents = lastThrottleEvents + 1;
            lastThrottleEvents = sys.throttleEvents;
            String reason = thermalThrottled ? "系统热状态=" + sys.thermalLabel : "CPU scaling_max_freq 降低";
            lastThrottleEvent = formatTime(snapshot.timestampMs) + " " + reason;
        } else {
            sys.throttleEvents = lastThrottleEvents;
        }
        sys.lastThrottleEvent = lastThrottleEvent;
        wasThrottled = throttled;
    }

    private int lastThrottleEvents = 0;
    private String lastThrottleEvent = "N/A";

    private void readMemInfo(SystemMetric sys) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader("/proc/meminfo"));
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split("\\s+");
                if (parts.length < 2) continue;
                long kb;
                try {
                    kb = Long.parseLong(parts[1]);
                } catch (Throwable ignored) {
                    continue;
                }
                String key = parts[0];
                applyMemInfoValue(sys, key, kb);
            }
        } catch (Throwable t) {
            String msg = t.getMessage();
            sys.memError = "读取失败: " + t.getClass().getSimpleName()
                    + (msg == null || msg.length() == 0 ? "" : " " + msg);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (sys.memTotalKb > 0L && sys.memAvailableKb >= 0L) {
            sys.memUsedKb = Math.max(0L, sys.memTotalKb - sys.memAvailableKb);
        } else if (sys.memError.length() == 0) {
            sys.memError = "缺少 MemTotal/MemAvailable";
        }
    }

    private static void parseMemInfoLine(String line, SystemMetric sys) {
        if (line == null) return;
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2) return;
        long kb;
        try {
            kb = Long.parseLong(parts[1]);
        } catch (Throwable ignored) {
            return;
        }
        applyMemInfoValue(sys, parts[0], kb);
    }

    private static void applyMemInfoValue(SystemMetric sys, String key, long kb) {
        if ("MemTotal:".equals(key)) sys.memTotalKb = kb;
        else if ("MemAvailable:".equals(key)) sys.memAvailableKb = kb;
        else if ("SwapTotal:".equals(key)) sys.swapTotalKb = kb;
        else if ("SwapFree:".equals(key)) sys.swapFreeKb = kb;
    }

    private Map<Integer, long[]> readProcStat(Map<String, String> rootData) {
        Map<Integer, long[]> result = new HashMap<Integer, long[]>();
        lastProcStatError = "";
        lastProcStatFromRoot = false;
        BufferedReader reader = null;
        try {
            if (!cpuStatFile.exists()) {
                lastProcStatError = "/proc/stat 不存在";
            } else if (!cpuStatFile.canRead()) {
                lastProcStatError = "/proc/stat 无读取权限";
            } else {
                reader = new BufferedReader(new FileReader(cpuStatFile));
                String line;
                while ((line = reader.readLine()) != null) {
                    parseProcStatLine(line, result);
                }
            }
            if (result.isEmpty() && lastProcStatError.length() == 0) {
                lastProcStatError = "/proc/stat 无 cpu 行";
            }
        } catch (Throwable t) {
            String msg = t.getMessage();
            lastProcStatError = "/proc/stat 读取失败: " + t.getClass().getSimpleName()
                    + (msg == null || msg.length() == 0 ? "" : " " + msg);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (result.isEmpty() || lastProcStatError.length() > 0) {
            String rootProc = rootTextFull(rootData, "/proc/stat");
            if (rootProc != null) {
                Map<Integer, long[]> parsed = new HashMap<Integer, long[]>();
                String[] lines = rootProc.split("\\r?\\n");
                for (String line : lines) parseProcStatLine(line, parsed);
                if (!parsed.isEmpty()) {
                    result.clear();
                    result.putAll(parsed);
                    lastProcStatError = "";
                    lastProcStatFromRoot = true;
                } else if (lastProcStatError.length() == 0) {
                    lastProcStatError = "/proc/stat (root) 无 cpu 行";
                }
            }
        }
        return result;
    }

    private static void parseProcStatLine(String line, Map<Integer, long[]> out) {
        if (line == null || !line.startsWith("cpu")) return;
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 5) return;
        int id;
        if ("cpu".equals(parts[0])) {
            id = -1;
        } else {
            try {
                id = Integer.parseInt(parts[0].substring(3));
            } catch (Throwable ignored) {
                return;
            }
        }
        long total = 0L;
        long idle = 0L;
        for (int i = 1; i < parts.length && i <= 8; i++) {
            long value;
            try {
                value = Long.parseLong(parts[i]);
            } catch (Throwable ignored) {
                value = 0L;
            }
            total += value;
            if (i == 4 || i == 5) idle += value;
        }
        out.put(Integer.valueOf(id), new long[]{total, idle});
    }

    private static boolean readOnline(File cpuDir, int cpu) {
        File online = new File(cpuDir, "online");
        if (!online.exists()) return true;
        long value = DeviceInspector.readLong(online);
        return value != 0L;
    }

    private static float clampPercent(float value) {
        if (Float.isNaN(value)) return Float.NaN;
        return Math.max(0f, Math.min(100f, value));
    }

    private static String statusLabel(int status) {
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING:
                return "充电中";
            case BatteryManager.BATTERY_STATUS_DISCHARGING:
                return "放电中";
            case BatteryManager.BATTERY_STATUS_FULL:
                return "已充满";
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING:
                return "未充电";
            default:
                return "N/A";
        }
    }

    private static String pluggedLabel(int plugged) {
        switch (plugged) {
            case BatteryManager.BATTERY_PLUGGED_AC:
                return "AC";
            case BatteryManager.BATTERY_PLUGGED_USB:
                return "USB";
            case BatteryManager.BATTERY_PLUGGED_WIRELESS:
                return "无线";
            case 0:
                return "无";
            default:
                return "其他(" + plugged + ")";
        }
    }

    private static String formatTime(long timestampMs) {
        return new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date(timestampMs));
    }
}
