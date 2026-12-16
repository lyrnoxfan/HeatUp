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
    }

    public static final class ClusterMetric {
        public String name = "";
        public String cpus = "";
        public String governor = "N/A";
        public long curFreqKHz = -1L;
        public long maxFreqKHz = -1L;
        public String source = "N/A";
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
    }

    public static final class Snapshot {
        public long timestampMs;
        public long sampleIntervalMs;
        public CpuMetric cpu = new CpuMetric();
        public GpuMetric gpu = new GpuMetric();
        public BatteryMetric battery = new BatteryMetric();
        public SystemMetric system = new SystemMetric();
        public ThermalMonitor.Reading thermal;
    }

    private final Context context;
    private final DeviceInspector inspector;
    private final ThermalMonitor thermalMonitor;
    private final File cpuStatFile = new File("/proc/stat");
    private final File batteryDir = new File("/sys/class/power_supply/battery");

    private Map<Integer, long[]> prevCpuStat = new HashMap<Integer, long[]>();
    private long[] prevAggregateStat;
    private long lastSampleNs;
    private float prevPowerW = Float.NaN;
    private long prevPowerNs;
    private boolean wasThrottled;

    public DeviceMonitor(Context context) {
        this.context = context.getApplicationContext();
        this.inspector = DeviceInspector.inspect();
        this.thermalMonitor = new ThermalMonitor(this.context);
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
        snapshot.thermal = thermalMonitor.read();
        sampleCpu(snapshot);
        sampleGpu(snapshot);
        sampleBattery(snapshot, nowNs);
        sampleSystem(snapshot, nowNs);
        return snapshot;
    }

    private void sampleCpu(Snapshot snapshot) {
        Map<Integer, long[]> current = readProcStat();
        long[] aggregate = current.get(Integer.valueOf(-1));
        if (aggregate != null && prevAggregateStat != null) {
            long dt = aggregate[0] - prevAggregateStat[0];
            long di = aggregate[1] - prevAggregateStat[1];
            if (dt > 0L) {
                snapshot.cpu.avgUtilPercent = clampPercent((dt - di) * 100f / dt);
                snapshot.cpu.sourceUtil = "/proc/stat delta";
            }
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
            long cur = DeviceInspector.readLong(curFile);
            if (cur <= 0L && policy != null) {
                cur = DeviceInspector.readLong(new File(policy.dirPath, "scaling_cur_freq"));
                core.sourceFreq = "sysfs:" + policy.dirPath + "/scaling_cur_freq";
            } else if (cur > 0L) {
                core.sourceFreq = "sysfs:" + curFile.getAbsolutePath();
            }
            core.curFreqKHz = cur;
            long max = DeviceInspector.readLong(maxFile);
            if (max <= 0L && policy != null) max = policy.maxFreqKHz;
            core.maxFreqKHz = max;
            String gov = DeviceInspector.readFirstLine(govFile);
            if (gov.length() == 0 && policy != null) gov = policy.governor;
            if (gov.length() > 0) core.governor = gov;
            long[] stat = current.get(Integer.valueOf(i));
            long[] prev = prevCpuStat.get(Integer.valueOf(i));
            if (stat != null && prev != null) {
                long dt = stat[0] - prev[0];
                long di = stat[1] - prev[1];
                if (dt > 0L) {
                    core.utilPercent = clampPercent((dt - di) * 100f / dt);
                    core.sourceUtil = "/proc/stat cpu" + i + " delta";
                }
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
            cluster.governor = policy.governor.length() == 0 ? "N/A" : policy.governor;
            File dir = new File(policy.dirPath);
            cluster.curFreqKHz = DeviceInspector.readLong(new File(dir, "scaling_cur_freq"));
            cluster.maxFreqKHz = DeviceInspector.readLong(new File(dir, "scaling_max_freq"));
            if (cluster.maxFreqKHz <= 0L) cluster.maxFreqKHz = policy.maxFreqKHz;
            cluster.source = "sysfs:" + policy.dirPath;
            snapshot.cpu.clusters.add(cluster);
        }
    }

    private void sampleGpu(Snapshot snapshot) {
        DeviceInspector.GpuNodes nodes = inspector.gpu;
        GpuMetric gpu = snapshot.gpu;
        if (nodes == null || !nodes.isAvailable()) {
            gpu.available = false;
            gpu.state = "N/A";
            return;
        }
        gpu.available = true;
        gpu.state = "可读取";
        if (nodes.modelPath != null && nodes.modelPath.length() > 0) {
            String model = DeviceInspector.readFirstLine(new File(nodes.modelPath));
            if (model.length() > 0) gpu.model = model;
        }
        if (nodes.freqPath != null && nodes.freqPath.length() > 0) {
            long raw = DeviceInspector.readLong(new File(nodes.freqPath));
            if (raw > 0L) {
                gpu.curFreqHz = nodes.kgsl || raw >= 10_000_000L ? raw : raw * 1000L;
                gpu.sourceFreq = "sysfs:" + nodes.freqPath;
            }
        }
        if (nodes.maxFreqPath != null && nodes.maxFreqPath.length() > 0) {
            long raw = DeviceInspector.readLong(new File(nodes.maxFreqPath));
            if (raw > 0L) {
                gpu.maxFreqHz = nodes.kgsl || raw >= 10_000_000L ? raw : raw * 1000L;
            }
        }
        if (nodes.utilPath != null && nodes.utilPath.length() > 0) {
            float raw = DeviceInspector.readFloat(new File(nodes.utilPath));
            if (!Float.isNaN(raw) && raw >= 0f && raw <= 100f) {
                gpu.utilPercent = raw;
                gpu.sourceUtil = "sysfs:" + nodes.utilPath;
            }
        }
        if (nodes.tempPath != null && nodes.tempPath.length() > 0) {
            float raw = DeviceInspector.readFloat(new File(nodes.tempPath));
            float temp = ThermalClassifier.normalizeThermalC(raw);
            if (!Float.isNaN(temp)) {
                gpu.tempC = temp;
                gpu.sourceTemp = "sysfs:" + nodes.tempPath;
            }
        }
        if (Float.isNaN(gpu.tempC) && snapshot.thermal != null
                && !Float.isNaN(snapshot.thermal.gpuTemp)) {
            gpu.tempC = snapshot.thermal.gpuTemp;
            gpu.sourceTemp = snapshot.thermal.gpuTempSource;
        }
        if (nodes.governorPath != null && nodes.governorPath.length() > 0) {
            String gov = DeviceInspector.readFirstLine(new File(nodes.governorPath));
            if (gov.length() > 0) gpu.governor = gov;
        }
    }

    private void sampleBattery(Snapshot snapshot, long nowNs) {
        BatteryMetric b = snapshot.battery;
        ThermalMonitor.Reading thermal = snapshot.thermal;
        if (thermal != null) {
            b.tempC = thermal.batteryTemp;
            b.sourceTemp = thermal.batterySource;
        }
        Intent batteryIntent = null;
        try {
            batteryIntent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) {
        }
        if (batteryIntent != null) {
            int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if (level >= 0 && scale > 0) {
                b.levelPercent = Math.round(level * 100f / scale);
                b.sourceLevel = "BatteryManager.EXTRA_LEVEL/EXTRA_SCALE";
            }
            b.status = statusLabel(batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS, -1));
            b.plugged = pluggedLabel(batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));
        }
        long voltageRaw = DeviceInspector.readLong(new File(batteryDir, "voltage_now"));
        if (voltageRaw >= 2_500_000L && voltageRaw <= 5_500_000L) {
            b.voltageV = voltageRaw / 1_000_000f;
            b.sourceVoltage = "sysfs:" + batteryDir.getAbsolutePath() + "/voltage_now (uV)";
        } else if (batteryIntent != null) {
            int mv = batteryIntent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            if (mv > 2500 && mv < 5500) {
                b.voltageV = mv / 1000f;
                b.sourceVoltage = "BatteryManager.EXTRA_VOLTAGE (mV)";
            }
        }
        float currentRaw = DeviceInspector.readFloat(new File(batteryDir, "current_now"));
        if (!Float.isNaN(currentRaw)) {
            b.currentUnit = ThermalClassifier.currentUnit(currentRaw);
            b.currentA = ThermalClassifier.normalizeCurrentA(currentRaw);
            b.sourceCurrent = "sysfs:" + batteryDir.getAbsolutePath() + "/current_now (unit inferred "
                    + b.currentUnit + ", raw=" + currentRaw + ")";
            if (!Float.isNaN(b.currentA)) {
                b.currentSign = b.currentA > 0f ? "正：流入电池" : (b.currentA < 0f ? "负：流出电池" : "零");
            }
        }
        if (!Float.isNaN(b.voltageV) && !Float.isNaN(b.currentA)) {
            b.powerW = b.voltageV * b.currentA;
            b.sourcePower = "P = U × I (signed net battery power)";
        }
        b.energyWh = energyWhAccumulate(b.powerW, nowNs);
    }

    private double energyWhAccumulate(float powerW, long nowNs) {
        if (Float.isNaN(powerW)) {
            prevPowerW = Float.NaN;
            prevPowerNs = 0L;
            return energyWh;
        }
        if (prevPowerNs > 0L && !Float.isNaN(prevPowerW) && nowNs > prevPowerNs) {
            double hours = (nowNs - prevPowerNs) / 3_600_000_000_000.0;
            energyWh += ((prevPowerW + powerW) * 0.5) * hours;
        }
        prevPowerW = powerW;
        prevPowerNs = nowNs;
        return energyWh;
    }

    private double energyWh = 0.0;

    private void sampleSystem(Snapshot snapshot, long nowNs) {
        SystemMetric sys = snapshot.system;
        ThermalMonitor.Reading thermal = snapshot.thermal;
        if (thermal != null) {
            sys.thermalStatus = thermal.thermalStatus;
            sys.thermalLabel = thermal.thermalLabel;
            sys.thermalSource = thermal.thermalSource;
            sys.thermalZoneCount = thermal.sensors.size();
            for (ThermalSensor sensor : thermal.sensors) {
                if (sensor.isValid()) sys.thermalZoneValid++;
            }
        }
        readMemInfo(sys);
        sys.uptimeMs = SystemClock.elapsedRealtime();
        String load = DeviceInspector.readFirstLine(new File("/proc/loadavg"));
        if (load.length() > 0) {
            String[] parts = load.split("\\s+");
            if (parts.length >= 3) {
                try {
                    sys.load1 = Double.parseDouble(parts[0]);
                    sys.load5 = Double.parseDouble(parts[1]);
                    sys.load15 = Double.parseDouble(parts[2]);
                } catch (Throwable ignored) {
                }
            }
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
                if ("MemTotal:".equals(key)) sys.memTotalKb = kb;
                else if ("MemAvailable:".equals(key)) sys.memAvailableKb = kb;
                else if ("SwapTotal:".equals(key)) sys.swapTotalKb = kb;
                else if ("SwapFree:".equals(key)) sys.swapFreeKb = kb;
            }
        } catch (Throwable ignored) {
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
        }
    }

    private Map<Integer, long[]> readProcStat() {
        Map<Integer, long[]> result = new HashMap<Integer, long[]>();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(cpuStatFile));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("cpu")) continue;
                String[] parts = line.trim().split("\\s+");
                if (parts.length < 5) continue;
                int id;
                if ("cpu".equals(parts[0])) {
                    id = -1;
                } else {
                    try {
                        id = Integer.parseInt(parts[0].substring(3));
                    } catch (Throwable ignored) {
                        continue;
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
                result.put(Integer.valueOf(id), new long[]{total, idle});
            }
        } catch (Throwable ignored) {
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return result;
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
