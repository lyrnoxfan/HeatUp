package com.lyrnox.heatup;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Scans thermal zones and battery sensors, classifies them by vendor naming
 * conventions and reports missing/unreadable data as NaN instead of guessing.
 */
public final class ThermalMonitor {
    public static final class Reading {
        public float batteryTemp = Float.NaN;
        public String batterySource = "N/A";
        public String batteryReason = "N/A";
        public float cpuTemp = Float.NaN;
        public String cpuTempSource = "N/A";
        public float gpuTemp = Float.NaN;
        public String gpuTempSource = "N/A";
        public float socTemp = Float.NaN;
        public String socTempSource = "N/A";
        public float skinTemp = Float.NaN;
        public String skinTempSource = "N/A";
        public float pmicTemp = Float.NaN;
        public String pmicTempSource = "N/A";
        public int thermalStatus = -1;
        public String thermalLabel = "N/A";
        public String thermalSource = "N/A";
        public long sampledAtMs;
        public List<ThermalSensor> sensors = new ArrayList<ThermalSensor>();

        public float getTemp(String field) {
            if ("battery".equals(field)) return batteryTemp;
            if ("cpu".equals(field)) return cpuTemp;
            if ("gpu".equals(field)) return gpuTemp;
            if ("soc".equals(field)) return socTemp;
            if ("skin".equals(field)) return skinTemp;
            if ("pmic".equals(field)) return pmicTemp;
            return Float.NaN;
        }
    }

    private static final class Zone {
        String id;
        File zoneDir;
        File tempFile;
        String type;
        String category;
        File modeFile;
    }

    private final Context context;
    private final PowerManager powerManager;
    private final List<Zone> zones = new ArrayList<Zone>();
    private final List<ThermalSensor> cachedSensors = new ArrayList<ThermalSensor>();
    private volatile boolean zonesScanned;
    private long lastScanMs;

    public ThermalMonitor(Context context) {
        this.context = context.getApplicationContext();
        this.powerManager = (PowerManager) this.context.getSystemService(Context.POWER_SERVICE);
    }

    public void rescan() {
        synchronized (zones) {
            zones.clear();
            synchronized (cachedSensors) {
                cachedSensors.clear();
            }
            zonesScanned = false;
            lastScanMs = 0L;
        }
        scanZones();
    }

    public List<ThermalSensor> getLastSensors() {
        synchronized (cachedSensors) {
            return new ArrayList<ThermalSensor>(cachedSensors);
        }
    }

    public Reading read() {
        Reading r = readProtection();
        readSensors(r, false);
        return r;
    }

    /** Service/dashboard only: skip unrelated sysfs nodes and full sensor records. */
    public Reading readSummary() {
        Reading r = readProtection();
        readSensors(r, true);
        return r;
    }

    public Reading readProtection() {
        Reading r = new Reading();
        r.sampledAtMs = System.currentTimeMillis();
        readBattery(r);
        readThermalStatus(r);
        return r;
    }

    private void readBattery(Reading r) {
        try {
            Intent intent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int raw = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (raw != Integer.MIN_VALUE) {
                    float value = ThermalClassifier.normalizeBatteryTenthsC(raw);
                    if (!Float.isNaN(value)) {
                        r.batteryTemp = value;
                        r.batterySource = "BatteryManager.EXTRA_TEMPERATURE";
                        r.batteryReason = "";
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        String[] paths = new String[]{
                "/sys/class/power_supply/battery/temp",
                "/sys/class/power_supply/Battery/temp",
                "/sys/class/power_supply/bms/temp"
        };
        for (String path : paths) {
            float raw = readRaw(new File(path));
            if (!Float.isNaN(raw)) {
                float value = ThermalClassifier.normalizeBatterySysfsC(raw);
                if (!Float.isNaN(value)) {
                    r.batteryTemp = value;
                    r.batterySource = "sysfs:" + path;
                    r.batteryReason = "";
                    return;
                }
            }
        }
        r.batteryTemp = Float.NaN;
        r.batterySource = "N/A";
        r.batteryReason = "无可用电池温度源";
    }

    private void readSensors(Reading r, boolean summary) {
        scanZones();
        List<ThermalSensor> sensors = r.sensors;
        float[] best = new float[5];
        String[] bestSource = new String[5];
        java.util.Arrays.fill(best, Float.NaN);
        java.util.Arrays.fill(bestSource, "N/A");
        List<Zone> snapshot;
        synchronized (zones) {
            snapshot = new ArrayList<Zone>(zones);
        }
        for (Zone zone : snapshot) {
            String type = zone.type;
            String category = zone.category;
            int index = categoryIndex(category);
            if (summary && (index < 0 || index > 2)) continue;
            DeviceInspector.TextResult modeResult = DeviceInspector.readTextResult(zone.modeFile);
            String mode = modeResult.text.length() == 0 ? "unknown" : modeResult.text;
            DeviceInspector.FloatResult tempResult = zone.tempFile == null
                    ? new DeviceInspector.FloatResult(Float.NaN, "temp 文件不存在")
                    : DeviceInspector.readFloatResult(zone.tempFile);
            boolean readable = tempResult.error.length() == 0;
            float raw = tempResult.value;
            String status;
            String reason = "";
            float tempC = Float.NaN;
            if (ThermalClassifier.CAT_IGNORED.equals(category)) {
                status = "ignored";
                reason = "阈值/控制节点，不参与温度汇总";
            } else if (!readable || Float.isNaN(raw)) {
                status = "unreadable";
                reason = tempResult.error.length() > 0 ? tempResult.error : "读取或解析失败";
            } else if ("disabled".equalsIgnoreCase(mode)) {
                status = "disabled";
                reason = "mode=disabled";
            } else {
                tempC = ThermalClassifier.normalizeThermalC(raw);
                status = Float.isNaN(tempC) ? "invalid" : "ok";
                if (Float.isNaN(tempC)) reason = "无效温度值 raw=" + raw;
            }
            String source = "sysfs:" + (zone.tempFile == null ? zone.zoneDir.getAbsolutePath() : zone.tempFile.getAbsolutePath());
            if (index >= 0 && !Float.isNaN(tempC) && (Float.isNaN(best[index]) || tempC > best[index])) {
                best[index] = tempC;
                bestSource[index] = source + " (" + type + ")";
            }
            if (summary) continue;
            sensors.add(new ThermalSensor(zone.id, zone.zoneDir.getAbsolutePath(),
                    zone.tempFile == null ? "" : zone.tempFile.getAbsolutePath(),
                    type, category, mode, readable, status, raw, tempC, source, reason));
        }
        if (!summary) {
            synchronized (cachedSensors) {
                cachedSensors.clear();
                cachedSensors.addAll(sensors);
            }
        }
        int cpuIndex = categoryIndex(ThermalClassifier.CAT_CPU);
        int socIndex = categoryIndex(ThermalClassifier.CAT_SOC);
        int gpuIndex = categoryIndex(ThermalClassifier.CAT_GPU);
        int skinIndex = categoryIndex(ThermalClassifier.CAT_SKIN);
        int pmicIndex = categoryIndex(ThermalClassifier.CAT_PMIC);

        r.socTemp = best[socIndex];
        r.socTempSource = bestSource[socIndex];
        r.gpuTemp = best[gpuIndex];
        r.gpuTempSource = bestSource[gpuIndex];
        r.skinTemp = best[skinIndex];
        r.skinTempSource = bestSource[skinIndex];
        r.pmicTemp = best[pmicIndex];
        r.pmicTempSource = bestSource[pmicIndex];
        if (!Float.isNaN(best[cpuIndex])) {
            r.cpuTemp = best[cpuIndex];
            r.cpuTempSource = bestSource[cpuIndex];
        } else if (!Float.isNaN(best[socIndex])) {
            r.cpuTemp = best[socIndex];
            r.cpuTempSource = bestSource[socIndex];
        } else {
            r.cpuTemp = Float.NaN;
            r.cpuTempSource = "N/A";
        }
    }

    private static int categoryIndex(String category) {
        if (ThermalClassifier.CAT_CPU.equals(category)) return 0;
        if (ThermalClassifier.CAT_GPU.equals(category)) return 1;
        if (ThermalClassifier.CAT_SOC.equals(category)) return 2;
        if (ThermalClassifier.CAT_SKIN.equals(category)) return 3;
        if (ThermalClassifier.CAT_PMIC.equals(category)) return 4;
        return -1;
    }

    private void readThermalStatus(Reading r) {
        if (Build.VERSION.SDK_INT >= 29 && powerManager != null) {
            try {
                int status = powerManager.getCurrentThermalStatus();
                r.thermalStatus = status;
                r.thermalLabel = thermalLabel(status);
                r.thermalSource = "PowerManager.getCurrentThermalStatus";
                return;
            } catch (Throwable ignored) {
            }
        }
        r.thermalStatus = -1;
        r.thermalLabel = "N/A";
        r.thermalSource = "N/A";
    }

    private void scanZones() {
        long now = SystemClock.elapsedRealtime();
        synchronized (zones) {
            if (zonesScanned && now - lastScanMs < 30000L) return;
            try {
                File dir = new File("/sys/class/thermal");
                File[] children = dir.listFiles();
                if (children == null) {
                    zonesScanned = true;
                    lastScanMs = now;
                    return;
                }
                List<File> sorted = new ArrayList<File>();
                Collections.addAll(sorted, children);
                Collections.sort(sorted, new java.util.Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return zoneNumber(a.getName()) - zoneNumber(b.getName());
                    }
                });
                List<Zone> discovered = new ArrayList<Zone>();
                for (File child : sorted) {
                    if (child == null || !child.getName().startsWith("thermal_zone")) continue;
                    Zone zone = new Zone();
                    zone.id = child.getName();
                    zone.zoneDir = child;
                    zone.tempFile = new File(child, "temp");
                    DeviceInspector.TextResult typeResult =
                            DeviceInspector.readTextResult(new File(child, "type"));
                    zone.type = typeResult.text.trim();
                    zone.category = ThermalClassifier.classify(zone.type);
                    zone.modeFile = new File(child, "mode");
                    discovered.add(zone);
                }
                zones.clear();
                zones.addAll(discovered);
                zonesScanned = true;
                lastScanMs = now;
            } catch (Throwable ignored) {
                zonesScanned = true;
                lastScanMs = now;
            }
        }
    }

    private static int zoneNumber(String name) {
        try {
            return Integer.parseInt(name.substring("thermal_zone".length()));
        } catch (Throwable ignored) {
            return Integer.MAX_VALUE;
        }
    }

    private static float readRaw(File file) {
        String line = readFirstLine(file);
        if (line.length() == 0) return Float.NaN;
        try {
            return Float.parseFloat(line.trim());
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    private static String readFirstLine(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(file));
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static String thermalLabel(int status) {
        switch (status) {
            case 0:
                return "正常";
            case 1:
                return "轻微";
            case 2:
                return "中等";
            case 3:
                return "严重";
            case 4:
                return "临界";
            case 5:
                return "紧急";
            case 6:
                return "关机";
            default:
                return "N/A";
        }
    }
}
