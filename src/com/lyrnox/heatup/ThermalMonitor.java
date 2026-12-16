package com.lyrnox.heatup;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;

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
    }

    private final Context context;
    private final PowerManager powerManager;
    private final List<Zone> zones = new ArrayList<Zone>();
    private final List<ThermalSensor> cachedSensors = new ArrayList<ThermalSensor>();
    private volatile boolean zonesScanned;

    public ThermalMonitor(Context context) {
        this.context = context.getApplicationContext();
        this.powerManager = (PowerManager) this.context.getSystemService(Context.POWER_SERVICE);
    }

    public void rescan() {
        synchronized (zones) {
            zones.clear();
            cachedSensors.clear();
            zonesScanned = false;
        }
        scanZones();
    }

    public List<ThermalSensor> getLastSensors() {
        synchronized (cachedSensors) {
            return new ArrayList<ThermalSensor>(cachedSensors);
        }
    }

    public Reading read() {
        Reading r = new Reading();
        r.sampledAtMs = System.currentTimeMillis();
        readBattery(r);
        readSensors(r);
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
                    return;
                }
            }
        }
        r.batteryTemp = Float.NaN;
        r.batterySource = "N/A";
    }

    private void readSensors(Reading r) {
        scanZones();
        List<ThermalSensor> sensors = new ArrayList<ThermalSensor>();
        List<Zone> snapshot;
        synchronized (zones) {
            snapshot = new ArrayList<Zone>(zones);
        }
        for (Zone zone : snapshot) {
            String type = zone.type == null ? "" : zone.type.trim();
            String category = ThermalClassifier.classify(type);
            String mode = readFirstLine(new File(zone.zoneDir, "mode"));
            if (mode.length() == 0) mode = "unknown";
            boolean readable = zone.tempFile != null && zone.tempFile.exists() && zone.tempFile.canRead();
            float raw = readable ? readRaw(zone.tempFile) : Float.NaN;
            String status;
            float tempC = Float.NaN;
            if (ThermalClassifier.CAT_IGNORED.equals(category)) {
                status = "ignored";
            } else if (!readable || Float.isNaN(raw)) {
                status = "unreadable";
            } else if ("disabled".equalsIgnoreCase(mode)) {
                status = "disabled";
            } else {
                tempC = ThermalClassifier.normalizeThermalC(raw);
                status = Float.isNaN(tempC) ? "invalid" : "ok";
            }
            String source = "sysfs:" + (zone.tempFile == null ? zone.zoneDir.getAbsolutePath() : zone.tempFile.getAbsolutePath());
            sensors.add(new ThermalSensor(zone.id, zone.zoneDir.getAbsolutePath(),
                    zone.tempFile == null ? "" : zone.tempFile.getAbsolutePath(),
                    type, category, mode, readable, status, raw, tempC, source));
        }
        synchronized (cachedSensors) {
            cachedSensors.clear();
            cachedSensors.addAll(sensors);
        }
        r.sensors = sensors;

        float[] best = new float[5];
        String[] bestSource = new String[5];
        for (int i = 0; i < best.length; i++) {
            best[i] = Float.NaN;
            bestSource[i] = "N/A";
        }
        for (ThermalSensor sensor : sensors) {
            if (!sensor.isValid()) continue;
            int index = categoryIndex(sensor.category);
            if (index < 0) continue;
            if (Float.isNaN(best[index]) || sensor.tempC > best[index]) {
                best[index] = sensor.tempC;
                bestSource[index] = sensor.source + " (" + sensor.type + ")";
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
        if (zonesScanned) return;
        synchronized (zones) {
            if (zonesScanned) return;
            zonesScanned = true;
            try {
                File dir = new File("/sys/class/thermal");
                File[] children = dir.listFiles();
                if (children == null) return;
                List<File> sorted = new ArrayList<File>();
                Collections.addAll(sorted, children);
                Collections.sort(sorted, new java.util.Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return zoneNumber(a.getName()) - zoneNumber(b.getName());
                    }
                });
                for (File child : sorted) {
                    if (child == null || !child.getName().startsWith("thermal_zone")) continue;
                    Zone zone = new Zone();
                    zone.id = child.getName();
                    zone.zoneDir = child;
                    zone.tempFile = new File(child, "temp");
                    zone.type = readFirstLine(new File(child, "type"));
                    zones.add(zone);
                }
            } catch (Throwable ignored) {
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
