package com.lyrnox.heatup;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Serializes monitor history to self-describing JSON or CSV. */
public final class MonitorExporter {
    private static final String APP_VERSION = "2.1.1";

    private MonitorExporter() {
    }

    public static String toJson(List<DeviceMonitor.Snapshot> history, DeviceInspector inspector) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        StringBuilder sb = new StringBuilder(16384);
        sb.append("{\n");
        sb.append("  \"app\": \"HeatUp\",\n");
        sb.append("  \"version\": ").append(str(APP_VERSION)).append(",\n");
        sb.append("  \"exportedAt\": ").append(str(iso.format(new Date()))).append(",\n");
        sb.append("  \"device\": {");
        sb.append("\"manufacturer\": ").append(str(inspector.manufacturer));
        sb.append(", \"model\": ").append(str(inspector.model));
        sb.append(", \"hardware\": ").append(str(inspector.hardware));
        sb.append(", \"soc\": ").append(str(inspector.socModel));
        sb.append(", \"androidRelease\": ").append(str(inspector.androidRelease));
        sb.append(", \"sdkInt\": ").append(inspector.sdkInt);
        sb.append(", \"kernel\": ").append(str(inspector.kernelVersion));
        sb.append(", \"cores\": ").append(inspector.cores);
        sb.append("},\n");
        sb.append("  \"units\": {\"temperature\": \"C\", \"frequencyCpu\": \"kHz\", \"frequencyGpu\": \"Hz\", ");
        sb.append("\"voltage\": \"V\", \"current\": \"A\", \"power\": \"W\", \"energy\": \"Wh\", ");
        sb.append("\"memory\": \"kB\", \"utilization\": \"%\"},\n");
        sb.append("  \"sampleCount\": ").append(history.size()).append(",\n");
        sb.append("  \"samples\": [\n");
        for (int si = 0; si < history.size(); si++) {
            DeviceMonitor.Snapshot s = history.get(si);
            if (si > 0) sb.append(",\n");
            sb.append("    {\n");
            sb.append("      \"timestampMs\": ").append(s.timestampMs).append(",\n");
            sb.append("      \"timestamp\": ").append(str(iso.format(new Date(s.timestampMs)))).append(",\n");
            sb.append("      \"sampleIntervalMs\": ").append(s.sampleIntervalMs).append(",\n");
            sb.append("      \"rootAssistAvailable\": ").append(s.rootAssistAvailable)
                    .append(", \"rootFilesRead\": ").append(s.rootFilesRead).append(",\n");

            DeviceMonitor.CpuMetric cpu = s.cpu;
            sb.append("      \"cpu\": {\"avgUtilPercent\": ").append(num(cpu.avgUtilPercent));
            sb.append(", \"sourceUtil\": ").append(str(cpu.sourceUtil));
            sb.append(", \"clusters\": [");
            for (int i = 0; i < cpu.clusters.size(); i++) {
                DeviceMonitor.ClusterMetric c = cpu.clusters.get(i);
                if (i > 0) sb.append(", ");
                sb.append("{\"name\": ").append(str(c.name))
                        .append(", \"cpus\": ").append(str(c.cpus))
                        .append(", \"governor\": ").append(str(c.governor))
                        .append(", \"curFreqKHz\": ").append(numLong(c.curFreqKHz))
                        .append(", \"maxFreqKHz\": ").append(numLong(c.maxFreqKHz))
                        .append(", \"source\": ").append(str(c.source))
                        .append(", \"freqError\": ").append(str(c.freqError))
                        .append(", \"governorError\": ").append(str(c.governorError))
                        .append("}");
            }
            sb.append("], \"cores\": [");
            for (int i = 0; i < cpu.cores.size(); i++) {
                DeviceMonitor.CoreMetric c = cpu.cores.get(i);
                if (i > 0) sb.append(", ");
                sb.append("{\"id\": ").append(c.id)
                        .append(", \"online\": ").append(c.online)
                        .append(", \"curFreqKHz\": ").append(numLong(c.curFreqKHz))
                        .append(", \"maxFreqKHz\": ").append(numLong(c.maxFreqKHz))
                        .append(", \"governor\": ").append(str(c.governor))
                        .append(", \"utilPercent\": ").append(num(c.utilPercent))
                        .append(", \"sourceFreq\": ").append(str(c.sourceFreq))
                        .append(", \"sourceUtil\": ").append(str(c.sourceUtil))
                        .append(", \"freqError\": ").append(str(c.freqError))
                        .append(", \"utilError\": ").append(str(c.utilError))
                        .append("}");
            }
            sb.append("]},\n");

            DeviceMonitor.GpuMetric g = s.gpu;
            sb.append("      \"gpu\": {\"available\": ").append(g.available)
                    .append(", \"state\": ").append(str(g.state))
                    .append(", \"model\": ").append(str(g.model))
                    .append(", \"curFreqHz\": ").append(numLong(g.curFreqHz))
                    .append(", \"maxFreqHz\": ").append(numLong(g.maxFreqHz))
                    .append(", \"utilPercent\": ").append(num(g.utilPercent))
                    .append(", \"tempC\": ").append(num(g.tempC))
                    .append(", \"governor\": ").append(str(g.governor))
                    .append(", \"sourceFreq\": ").append(str(g.sourceFreq))
                    .append(", \"sourceUtil\": ").append(str(g.sourceUtil))
                    .append(", \"sourceTemp\": ").append(str(g.sourceTemp))
                    .append(", \"modelError\": ").append(str(g.modelError))
                    .append(", \"freqError\": ").append(str(g.freqError))
                    .append(", \"utilError\": ").append(str(g.utilError))
                    .append(", \"tempError\": ").append(str(g.tempError))
                    .append(", \"governorError\": ").append(str(g.governorError))
                    .append("},\n");

            DeviceMonitor.BatteryMetric b = s.battery;
            sb.append("      \"battery\": {\"tempC\": ").append(num(b.tempC))
                    .append(", \"voltageV\": ").append(num(b.voltageV))
                    .append(", \"currentA\": ").append(num(b.currentA))
                    .append(", \"powerW\": ").append(num(b.powerW))
                    .append(", \"energyWh\": ").append(num(b.energyWh))
                    .append(", \"currentUnit\": ").append(str(b.currentUnit))
                    .append(", \"currentSign\": ").append(str(b.currentSign))
                    .append(", \"levelPercent\": ").append(b.levelPercent)
                    .append(", \"status\": ").append(str(b.status))
                    .append(", \"plugged\": ").append(str(b.plugged))
                    .append(", \"sourceTemp\": ").append(str(b.sourceTemp))
                    .append(", \"sourceVoltage\": ").append(str(b.sourceVoltage))
                    .append(", \"sourceCurrent\": ").append(str(b.sourceCurrent))
                    .append(", \"sourcePower\": ").append(str(b.sourcePower))
                    .append(", \"sourceLevel\": ").append(str(b.sourceLevel))
                    .append(", \"sourceEnergy\": ").append(str(b.sourceEnergy))
                    .append(", \"tempError\": ").append(str(b.tempError))
                    .append(", \"voltageError\": ").append(str(b.voltageError))
                    .append(", \"currentError\": ").append(str(b.currentError))
                    .append(", \"powerError\": ").append(str(b.powerError))
                    .append(", \"levelError\": ").append(str(b.levelError))
                    .append("},\n");

            DeviceMonitor.SystemMetric sys = s.system;
            sb.append("      \"system\": {\"memTotalKb\": ").append(numLong(sys.memTotalKb))
                    .append(", \"memAvailableKb\": ").append(numLong(sys.memAvailableKb))
                    .append(", \"memUsedKb\": ").append(numLong(sys.memUsedKb))
                    .append(", \"swapTotalKb\": ").append(numLong(sys.swapTotalKb))
                    .append(", \"swapFreeKb\": ").append(numLong(sys.swapFreeKb))
                    .append(", \"thermalStatus\": ").append(sys.thermalStatus)
                    .append(", \"thermalLabel\": ").append(str(sys.thermalLabel))
                    .append(", \"thermalSource\": ").append(str(sys.thermalSource))
                    .append(", \"thermalZoneCount\": ").append(sys.thermalZoneCount)
                    .append(", \"thermalZoneValid\": ").append(sys.thermalZoneValid)
                    .append(", \"throttleEvents\": ").append(sys.throttleEvents)
                    .append(", \"lastThrottleEvent\": ").append(str(sys.lastThrottleEvent))
                    .append(", \"uptimeMs\": ").append(numLong(sys.uptimeMs))
                    .append(", \"load1\": ").append(num(sys.load1))
                    .append(", \"load5\": ").append(num(sys.load5))
                    .append(", \"load15\": ").append(num(sys.load15))
                    .append(", \"sourceMem\": ").append(str(sys.sourceMem))
                    .append(", \"sourceUptime\": ").append(str(sys.sourceUptime))
                    .append(", \"sourceLoad\": ").append(str(sys.sourceLoad))
                    .append(", \"memError\": ").append(str(sys.memError))
                    .append(", \"loadError\": ").append(str(sys.loadError))
                    .append(", \"thermalError\": ").append(str(sys.thermalError))
                    .append("},\n");

            ThermalMonitor.Reading t = s.thermal;
            sb.append("      \"thermal\": {");
            if (t != null) {
                sb.append("\"status\": ").append(t.thermalStatus)
                        .append(", \"label\": ").append(str(t.thermalLabel))
                        .append(", \"source\": ").append(str(t.thermalSource))
                        .append(", \"batteryTemp\": ").append(num(t.batteryTemp))
                        .append(", \"batterySource\": ").append(str(t.batterySource))
                        .append(", \"batteryReason\": ").append(str(t.batteryReason))
                        .append(", \"cpuTemp\": ").append(num(t.cpuTemp))
                        .append(", \"cpuTempSource\": ").append(str(t.cpuTempSource))
                        .append(", \"gpuTemp\": ").append(num(t.gpuTemp))
                        .append(", \"gpuTempSource\": ").append(str(t.gpuTempSource))
                        .append(", \"socTemp\": ").append(num(t.socTemp))
                        .append(", \"socTempSource\": ").append(str(t.socTempSource))
                        .append(", \"skinTemp\": ").append(num(t.skinTemp))
                        .append(", \"skinTempSource\": ").append(str(t.skinTempSource))
                        .append(", \"pmicTemp\": ").append(num(t.pmicTemp))
                        .append(", \"pmicTempSource\": ").append(str(t.pmicTempSource))
                        .append(", \"sensors\": [");
                for (int i = 0; i < t.sensors.size(); i++) {
                    ThermalSensor sensor = t.sensors.get(i);
                    if (i > 0) sb.append(", ");
                    sb.append("{\"id\": ").append(str(sensor.id))
                            .append(", \"type\": ").append(str(sensor.type))
                            .append(", \"category\": ").append(str(sensor.category))
                            .append(", \"mode\": ").append(str(sensor.mode))
                            .append(", \"readable\": ").append(sensor.readable)
                            .append(", \"status\": ").append(str(sensor.status))
                            .append(", \"raw\": ").append(num(sensor.raw))
                            .append(", \"tempC\": ").append(num(sensor.tempC))
                            .append(", \"source\": ").append(str(sensor.source))
                            .append(", \"reason\": ").append(str(sensor.reason))
                            .append("}");
                }
                sb.append("]");
            }
            sb.append("}\n      }");
        }
        sb.append("\n  ]\n}\n");
        return sb.toString();
    }

    public static String toCsv(List<DeviceMonitor.Snapshot> history, DeviceInspector inspector) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        int maxCores = inspector.cores;
        for (DeviceMonitor.Snapshot s : history) {
            if (s.cpu != null && s.cpu.cores.size() > maxCores) maxCores = s.cpu.cores.size();
        }
        StringBuilder header = new StringBuilder();
        header.append("timestamp_iso,timestamp_ms,sample_interval_ms,app_version,manufacturer,model,hardware,soc,")
                .append("android_release,sdk_int,kernel,cores,cpu_avg_util_pct,cpu_util_source,cpu_temp_c,cpu_temp_source,")
                .append("root_assist,root_files_read,")
                .append("gpu_freq_hz,gpu_util_pct,gpu_temp_c,gpu_temp_source,battery_temp_c,battery_voltage_v,")
                .append("battery_current_a,battery_power_w,battery_energy_wh,battery_level_pct,battery_status,")
                .append("mem_total_kb,mem_used_kb,swap_total_kb,thermal_status,thermal_label,load1,load5,load15,")
                .append("thermal_zones_valid,thermal_zones_total");
        for (int i = 0; i < maxCores; i++) {
            header.append(",cpu").append(i).append("_freq_khz,cpu").append(i).append("_util_pct");
        }
        StringBuilder sb = new StringBuilder(8192);
        sb.append(header).append("\r\n");
        for (DeviceMonitor.Snapshot s : history) {
            DeviceMonitor.CpuMetric cpu = s.cpu;
            DeviceMonitor.GpuMetric gpu = s.gpu;
            DeviceMonitor.BatteryMetric b = s.battery;
            DeviceMonitor.SystemMetric sys = s.system;
            ThermalMonitor.Reading t = s.thermal;
            sb.append(csv(iso.format(new Date(s.timestampMs)))).append(',')
                    .append(s.timestampMs).append(',')
                    .append(s.sampleIntervalMs).append(',')
                    .append(csv(APP_VERSION)).append(',')
                    .append(csv(inspector.manufacturer)).append(',')
                    .append(csv(inspector.model)).append(',')
                    .append(csv(inspector.hardware)).append(',')
                    .append(csv(inspector.socModel)).append(',')
                    .append(csv(inspector.androidRelease)).append(',')
                    .append(inspector.sdkInt).append(',')
                    .append(csv(inspector.kernelVersion)).append(',')
                    .append(inspector.cores).append(',')
                    .append(csv(numOrEmpty(cpu.avgUtilPercent))).append(',')
                    .append(csv(cpu.sourceUtil)).append(',')
                    .append(csv(t == null ? "" : numOrEmpty(t.cpuTemp))).append(',')
                    .append(csv(t == null ? "" : t.cpuTempSource)).append(',')
                    .append(s.rootAssistAvailable).append(',')
                    .append(s.rootFilesRead).append(',')
                    .append(csv(numOrEmpty(gpu.curFreqHz))).append(',')
                    .append(csv(numOrEmpty(gpu.utilPercent))).append(',')
                    .append(csv(numOrEmpty(gpu.tempC))).append(',')
                    .append(csv(gpu.sourceTemp)).append(',')
                    .append(csv(numOrEmpty(b.tempC))).append(',')
                    .append(csv(numOrEmpty(b.voltageV))).append(',')
                    .append(csv(numOrEmpty(b.currentA))).append(',')
                    .append(csv(numOrEmpty(b.powerW))).append(',')
                    .append(csv(numOrEmpty(b.energyWh))).append(',')
                    .append(b.levelPercent).append(',')
                    .append(csv(b.status)).append(',')
                    .append(csv(numOrEmpty(sys.memTotalKb))).append(',')
                    .append(csv(numOrEmpty(sys.memUsedKb))).append(',')
                    .append(csv(numOrEmpty(sys.swapTotalKb))).append(',')
                    .append(sys.thermalStatus).append(',')
                    .append(csv(sys.thermalLabel)).append(',')
                    .append(csv(numOrEmpty(sys.load1))).append(',')
                    .append(csv(numOrEmpty(sys.load5))).append(',')
                    .append(csv(numOrEmpty(sys.load15))).append(',')
                    .append(sys.thermalZoneValid).append(',')
                    .append(sys.thermalZoneCount);
            for (int i = 0; i < maxCores; i++) {
                if (i < cpu.cores.size()) {
                    DeviceMonitor.CoreMetric c = cpu.cores.get(i);
                    sb.append(',').append(csv(numOrEmpty(c.curFreqKHz)))
                            .append(',').append(csv(numOrEmpty(c.utilPercent)));
                } else {
                    sb.append(",,");
                }
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    private static String numOrEmpty(float v) {
        return (Float.isNaN(v) || Float.isInfinite(v)) ? "" : String.format(Locale.US, "%.6g", v);
    }

    private static String numOrEmpty(double v) {
        return (Double.isNaN(v) || Double.isInfinite(v)) ? "" : String.format(Locale.US, "%.6g", v);
    }

    private static String numOrEmpty(long v) {
        return v < 0L ? "" : String.valueOf(v);
    }

    private static String num(float v) {
        return (Float.isNaN(v) || Float.isInfinite(v)) ? "null" : String.format(Locale.US, "%.6g", v);
    }

    private static String num(double v) {
        return (Double.isNaN(v) || Double.isInfinite(v)) ? "null" : String.format(Locale.US, "%.6g", v);
    }

    private static String numLong(long v) {
        return v < 0L ? "null" : String.valueOf(v);
    }

    private static String str(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String csv(String s) {
        if (s == null) return "";
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
