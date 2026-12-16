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
import java.util.List;
import java.util.Locale;

public final class ThermalMonitor {
    public static final class Reading {
        public float batteryTemp = -1f;
        public float cpuTemp = -1f;
        public int thermalStatus = -1;
        public String thermalLabel = "未知";
    }

    private static final class Zone {
        File tempFile;
        String type;
    }

    private final Context context;
    private final PowerManager powerManager;
    private final List<Zone> zones = new ArrayList<Zone>();
    private boolean zonesScanned;

    public ThermalMonitor(Context context) {
        this.context = context.getApplicationContext();
        this.powerManager = (PowerManager) this.context.getSystemService(Context.POWER_SERVICE);
    }

    public Reading read() {
        Reading r = new Reading();
        r.batteryTemp = readBatteryTemp();
        r.cpuTemp = readCpuTemp();
        if (Build.VERSION.SDK_INT >= 29 && powerManager != null) {
            try {
                int status = powerManager.getCurrentThermalStatus();
                r.thermalStatus = status;
                r.thermalLabel = thermalLabel(status);
            } catch (Throwable t) {
                r.thermalStatus = -1;
                r.thermalLabel = "未知";
            }
        } else {
            r.thermalStatus = -1;
            r.thermalLabel = "正常";
        }
        return r;
    }

    private float readBatteryTemp() {
        try {
            Intent intent = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                int raw = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (raw != Integer.MIN_VALUE && raw > 0 && raw < 1000) {
                    return raw / 10f;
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
            if (raw > 0f) {
                float value = raw > 200f ? raw / 10f : raw;
                if (value >= 5f && value <= 90f) return value;
            }
        }
        return -1f;
    }

    private void scanZones() {
        if (zonesScanned) return;
        zonesScanned = true;
        try {
            File dir = new File("/sys/class/thermal");
            File[] children = dir.listFiles();
            if (children == null) return;
            for (File child : children) {
                if (child == null || !child.getName().startsWith("thermal_zone")) continue;
                File temp = new File(child, "temp");
                if (!temp.exists() || !temp.canRead()) continue;
                Zone zone = new Zone();
                zone.tempFile = temp;
                zone.type = readFirstLine(new File(child, "type"));
                zones.add(zone);
            }
        } catch (Throwable ignored) {
        }
    }

    private float readCpuTemp() {
        scanZones();
        if (zones.isEmpty()) return -1f;
        float bestPreferred = -1f;
        float bestAny = -1f;
        for (Zone zone : zones) {
            String type = zone.type == null ? "" : zone.type.toLowerCase(Locale.US);
            if (type.contains("trip") || type.contains("threshold") || type.contains("limit")
                    || type.contains("bcl") || type.contains("ibat") || type.contains("lvl")) {
                continue;
            }
            float raw = readRaw(zone.tempFile);
            if (raw <= 0f) continue;
            float value = normalizeThermal(raw);
            if (value < 10f || value > 125f) continue;
            if (value > bestAny) bestAny = value;
            if (!type.contains("battery") && (type.contains("cpu") || type.contains("soc")
                    || type.contains("gpu") || type.contains("tsens") || type.contains("cluster")
                    || type.contains("core") || type.contains("qmx") || type.contains("thermal"))) {
                if (value > bestPreferred) bestPreferred = value;
            }
        }
        return bestPreferred > 0f ? bestPreferred : bestAny;
    }

    private static float normalizeThermal(float raw) {
        if (raw > 1000f) return raw / 1000f;
        if (raw > 150f) return raw / 10f;
        return raw;
    }

    private static float readRaw(File file) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(file));
            String line = reader.readLine();
            if (line == null) return -1f;
            return Float.parseFloat(line.trim());
        } catch (Throwable ignored) {
            return -1f;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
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
                return "未知";
        }
    }
}
