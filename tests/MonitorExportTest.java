package com.lyrnox.heatup;

import java.io.IOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Exercise the Android model classes with synthetic readings; no device access. */
public final class MonitorExportTest {
    public static void main(String[] args) throws IOException {
        DeviceInspector device = new DeviceInspector(Collections.emptyList(), null, 2, "test",
                "设备", "A,\"B\"\nC", "soc", "kernel", "16", 36);
        List<DeviceMonitor.Snapshot> samples = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            DeviceMonitor.Snapshot sample = new DeviceMonitor.Snapshot();
            sample.timestampMs = 1000L * i;
            sample.thermal = new ThermalMonitor.Reading();
            sample.battery.energyWh = -0.123456789;
            sample.thermal.sensors.add(new ThermalSensor("zone0", "zone", "temp", "gpu", "GPU",
                    "enabled", true, "ok", 42500, 42.5f, "test", ""));
            samples.add(sample);
        }
        try (Writer out = Files.newBufferedWriter(Paths.get(args[0], "monitor.json"))) {
            MonitorExporter.writeJson(samples, device, out);
        }
        try (Writer out = Files.newBufferedWriter(Paths.get(args[0], "monitor.csv"))) {
            MonitorExporter.writeCsv(samples, device, out);
        }
        Writer failed = new Writer() {
            public void write(char[] buffer, int start, int len) throws IOException { throw new IOException(); }
            public void flush() {}
            public void close() {}
        };
        try {
            MonitorExporter.writeJson(samples, device, failed);
            throw new AssertionError("write failure swallowed");
        } catch (IOException expected) {
            System.out.println("Monitor writer failure propagated");
        }
    }
}
