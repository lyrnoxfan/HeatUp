package com.lyrnox.heatup;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedWriter;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MonitorActivity extends Activity {
    private static final long SAMPLE_INTERVAL_MS = 1000L;
    private static final int MAX_HISTORY = 600;
    private static final int REQUEST_EXPORT_JSON = 2001;
    private static final int REQUEST_EXPORT_CSV = 2002;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    private ExecutorService exportExecutor;
    private volatile int generation;
    private DeviceMonitor monitor;
    private LinearLayout content;
    private TextView tvUpdated;
    private TextView tvHistory;
    private final ArrayDeque<DeviceMonitor.Snapshot> history = new ArrayDeque<>(MAX_HISTORY);
    private final SimpleDateFormat sampleTime = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private long samplesRendered;

    private static final class Row {
        TextView value;
        TextView source;
    }

    private final List<Row> cpuAvgRows = new ArrayList<Row>();
    private Row cpuTempRow;
    private Row socTempRow;
    private final List<Row> gpuRows = new ArrayList<Row>();
    private final List<Row> batteryRows = new ArrayList<Row>();
    private final List<Row> systemRows = new ArrayList<Row>();
    private Row clustersRow;
    private Row coresRow;
    private Row thermalZonesRow;
    private TextView tvCores;
    private TextView tvClusters;
    private TextView tvThermalZones;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(0xFF0B0807);
        window.setNavigationBarColor(0xFF0B0807);
        setContentView(R.layout.activity_monitor);
        content = (LinearLayout) findViewById(R.id.monitorContent);
        tvUpdated = (TextView) findViewById(R.id.tvMonitorUpdated);
        tvHistory = (TextView) findViewById(R.id.tvMonitorHistory);
        findViewById(R.id.btnBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        executor = Executors.newSingleThreadExecutor();
        exportExecutor = Executors.newSingleThreadExecutor();
        findViewById(R.id.btnMonitorExportJson).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestExport("json");
            }
        });
        findViewById(R.id.btnMonitorExportCsv).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestExport("csv");
            }
        });
        buildUi();
    }

    private void buildUi() {
        content.removeAllViews();
        // CPU section
        LinearLayout cpu = addSection("CPU");
        cpuAvgRows.add(addRow(cpu, "平均利用率", "N/A", "来源: N/A"));
        cpuTempRow = addRow(cpu, "CPU 温度", "N/A", "来源: N/A");
        socTempRow = addRow(cpu, "SoC 温度", "N/A", "来源: N/A");
        clustersRow = addRow(cpu, "Cluster", "N/A", "来源: N/A");
        tvClusters = addMonoBlock(cpu, "N/A");
        coresRow = addRow(cpu, "各核心频率 / 利用率", "N/A", "来源: /proc/stat + sysfs");
        tvCores = addMonoBlock(cpu, "采样中…");

        // GPU section
        LinearLayout gpu = addSection("GPU");
        gpuRows.add(addRow(gpu, "状态 / 型号", "N/A", "来源: N/A"));
        gpuRows.add(addRow(gpu, "频率", "N/A", "来源: N/A"));
        gpuRows.add(addRow(gpu, "利用率", "N/A", "来源: N/A"));
        gpuRows.add(addRow(gpu, "温度", "N/A", "来源: N/A"));
        gpuRows.add(addRow(gpu, "Governor", "N/A", "来源: N/A"));

        // Battery section
        LinearLayout battery = addSection("Battery");
        batteryRows.add(addRow(battery, "温度", "N/A", "来源: N/A"));
        batteryRows.add(addRow(battery, "电压", "N/A", "来源: N/A"));
        batteryRows.add(addRow(battery, "电流", "N/A", "来源: N/A"));
        batteryRows.add(addRow(battery, "实时功率", "N/A", "来源: N/A"));
        batteryRows.add(addRow(battery, "累计能耗（本次监控）", "N/A", "来源: P=U×I 积分"));
        batteryRows.add(addRow(battery, "电量 / 状态 / 电源", "N/A", "来源: N/A"));

        // System section
        LinearLayout system = addSection("System");
        systemRows.add(addRow(system, "内存使用", "N/A", "来源: /proc/meminfo"));
        systemRows.add(addRow(system, "交换分区", "N/A", "来源: /proc/meminfo"));
        systemRows.add(addRow(system, "系统热状态", "N/A", "来源: N/A"));
        systemRows.add(addRow(system, "Thermal Zone 统计", "N/A", "来源: /sys/class/thermal"));
        systemRows.add(addRow(system, "降频事件（观测）", "N/A", "来源: Thermal API / scaling_max_freq"));
        systemRows.add(addRow(system, "运行时间", "N/A", "来源: SystemClock.elapsedRealtime"));
        systemRows.add(addRow(system, "Load average", "N/A", "来源: /proc/loadavg"));
        thermalZonesRow = addRow(system, "Thermal Zones", "N/A", "来源: /sys/class/thermal/thermal_zone*/temp");
        tvThermalZones = addMonoBlock(system, "采样中…");
    }

    private LinearLayout addSection(String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card_soft);
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        content.addView(card, lp);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(getColor(R.color.accent_light));
        tv.setTextSize(14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(tv);
        return card;
    }

    private Row addRow(LinearLayout parent, String label, String value, String source) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(9);
        parent.addView(row, lp);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView tvLabel = new TextView(this);
        tvLabel.setText(label);
        tvLabel.setTextColor(getColor(R.color.muted));
        tvLabel.setTextSize(12);
        top.addView(tvLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvValue = new TextView(this);
        tvValue.setText(value);
        tvValue.setTextColor(getColor(R.color.text));
        tvValue.setTextSize(13);
        tvValue.setGravity(Gravity.END);
        tvValue.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(tvValue);

        TextView tvSource = new TextView(this);
        tvSource.setText(source);
        tvSource.setTextColor(getColor(R.color.muted2));
        tvSource.setTextSize(9);
        tvSource.setLineSpacing(dp(1), 1f);
        row.addView(tvSource);

        Row holder = new Row();
        holder.value = tvValue;
        holder.source = tvSource;
        return holder;
    }

    private TextView addMonoBlock(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.text));
        tv.setTextSize(10);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        parent.addView(tv, lp);
        return tv;
    }

    private void setRow(Row row, String value, String source) {
        setChanged(row.value, value == null ? "N/A" : value);
        setChanged(row.source, source == null ? "来源: N/A" : source);
    }

    private static void setChanged(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    @Override
    protected void onResume() {
        super.onResume();
        requestSample(++generation, true);
    }

    @Override
    protected void onPause() {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        generation++;
        mainHandler.removeCallbacksAndMessages(null);
        if (executor != null) executor.shutdownNow();
        if (exportExecutor != null) exportExecutor.shutdown();
        super.onDestroy();
    }

    // One sample in flight. Old workers and callbacks cannot restart a paused session.
    private void requestSample(int session, boolean first) {
        if (session != generation || isFinishing() || isDestroyed()) return;
        executor.execute(new Runnable() {
            @Override public void run() {
                if (session != generation) return;
                try {
                    if (monitor == null) monitor = new DeviceMonitor(getApplicationContext());
                    if (session != generation) return;
                    if (first) monitor.breakContinuity();
                    postSample(session, monitor.sample(), null);
                } catch (Exception e) {
                    postSample(session, null, e.getClass().getSimpleName());
                }
            }
        });
    }

    private void postSample(int session, DeviceMonitor.Snapshot snapshot, String error) {
        if (session != generation) return;
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (session != generation || isFinishing() || isDestroyed()) return;
                if (snapshot != null) render(snapshot);
                else tvUpdated.setText("采样失败：" + error);
                mainHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        requestSample(session, snapshot == null);
                    }
                }, SAMPLE_INTERVAL_MS);
            }
        });
    }

    private void render(DeviceMonitor.Snapshot s) {
        if (isFinishing() || isDestroyed()) return;
        if (history.size() == MAX_HISTORY) history.removeFirst();
        history.addLast(s);
        samplesRendered++;
        setChanged(tvHistory, "历史 " + history.size() + " 条（最多 " + MAX_HISTORY + "）");
        tvUpdated.setText("采样时间 " + sampleTime.format(new Date(s.timestampMs))
                + " · 间隔 " + s.sampleIntervalMs + " ms · 只读采集，不施加负载 · "
                + (s.rootAssistAvailable
                ? "Root 增强 " + s.rootFilesRead + " 项" : "非 Root 读取"));
        if (samplesRendered == 1 || samplesRendered % 5 == 0) {
            Log.i("HeatUpMonitor", "root=" + s.rootAssistAvailable + " files=" + s.rootFilesRead
                    + " cpuUtil=" + s.cpu.avgUtilPercent + " cpuSrc=" + s.cpu.sourceUtil
                    + " gpuFreq=" + s.gpu.curFreqHz + " gpuUtil=" + s.gpu.utilPercent
                    + " gpuTemp=" + s.gpu.tempC + " gpuSrc=" + s.gpu.sourceTemp
                    + " battI=" + s.battery.currentA + " power=" + s.battery.powerW
                    + " load=" + s.system.load1);
        }

        // CPU
        setRow(cpuAvgRows.get(0), pct(s.cpu.avgUtilPercent), "来源: " + s.cpu.sourceUtil);
        if (s.thermal != null) {
            setRow(cpuTempRow, temp(s.thermal.cpuTemp),
                    "来源: " + sourceWithError(s.thermal.cpuTempSource,
                            Float.isNaN(s.thermal.cpuTemp) ? "无有效 CPU 温度源" : ""));
            setRow(socTempRow, temp(s.thermal.socTemp),
                    "来源: " + sourceWithError(s.thermal.socTempSource,
                            Float.isNaN(s.thermal.socTemp) ? "无有效 SoC 温度源" : ""));
        }
        StringBuilder clusters = new StringBuilder();
        for (DeviceMonitor.ClusterMetric c : s.cpu.clusters) {
            if (clusters.length() > 0) clusters.append("\n");
            clusters.append(c.name).append(" [").append(c.cpus).append("] ")
                    .append(c.governor).append(c.governorError.length() > 0
                            ? " (N/A: " + shortReason(c.governorError) + ")" : "").append("  ")
                    .append(freqKHz(c.curFreqKHz, c.freqError)).append(" / ").append(freqKHz(c.maxFreqKHz, ""));
        }
        String clusterText = clusters.length() == 0 ? "N/A" : clusters.toString();
        setRow(clustersRow, s.cpu.clusters.isEmpty() ? "N/A" : s.cpu.clusters.size() + " 个",
                "来源: /sys/devices/system/cpu/cpufreq/policy*/scaling_cur_freq");
        setChanged(tvClusters, clusterText);
        setRow(coresRow, s.cpu.cores.isEmpty() ? "N/A" : s.cpu.cores.size() + " 核",
                "来源: /proc/stat + /sys/devices/system/cpu/cpu*/cpufreq");
        StringBuilder cores = new StringBuilder();
        for (DeviceMonitor.CoreMetric c : s.cpu.cores) {
            if (cores.length() > 0) cores.append("\n");
            cores.append("cpu").append(c.id)
                    .append(c.online ? " " : " (离线)")
                    .append(" ").append(freqKHz(c.curFreqKHz, c.freqError))
                    .append("  util ").append(pct(c.utilPercent))
                    .append(c.utilError.length() > 0 && Float.isNaN(c.utilPercent)
                            ? " (" + shortReason(c.utilError) + ")" : "")
                    .append("  ").append(c.governor);
        }
        setChanged(tvCores, cores.length() == 0 ? "N/A" : cores.toString());

        // GPU
        DeviceMonitor.GpuMetric g = s.gpu;
        String gpuModel = "N/A".equals(g.model) && g.modelError.length() > 0
                ? "N/A (" + shortReason(g.modelError) + ")" : g.model;
        setRow(gpuRows.get(0), g.available ? (g.state + " · " + gpuModel) : "N/A（未发现 GPU 节点）",
                "来源: " + (monitor.getInspector().gpu.rootPath == null ? "N/A" : monitor.getInspector().gpu.rootPath));
        setRow(gpuRows.get(1), g.curFreqHz > 0 ? (fmtHz(g.curFreqHz) + " / " + fmtHz(g.maxFreqHz)) : "N/A",
                "来源: " + sourceWithError(g.sourceFreq, g.freqError));
        setRow(gpuRows.get(2), pct(g.utilPercent), "来源: " + sourceWithError(g.sourceUtil, g.utilError));
        setRow(gpuRows.get(3), temp(g.tempC), "来源: " + sourceWithError(g.sourceTemp, g.tempError));
        String govPath = monitor.getInspector().gpu.governorPath;
        String govSource = g.sourceGovernor != null && g.sourceGovernor.length() > 0
                && !"N/A".equals(g.sourceGovernor) ? g.sourceGovernor
                : (govPath == null || govPath.length() == 0 ? "N/A" : "sysfs:" + govPath);
        if (g.governorError.length() > 0 && !govSource.contains(g.governorError)) {
            govSource = govSource + " · " + g.governorError;
        }
        setRow(gpuRows.get(4), g.governor, "来源: " + govSource);

        // Battery
        DeviceMonitor.BatteryMetric b = s.battery;
        setRow(batteryRows.get(0), temp(b.tempC), "来源: " + sourceWithError(b.sourceTemp, b.tempError));
        setRow(batteryRows.get(1), Float.isNaN(b.voltageV) ? "N/A" : String.format(Locale.US, "%.3f V", b.voltageV),
                "来源: " + sourceWithError(b.sourceVoltage, b.voltageError));
        String currentText = Float.isNaN(b.currentA) ? "N/A"
                : String.format(Locale.US, "%.3f A（%s）", b.currentA, b.currentSign);
        setRow(batteryRows.get(2), currentText, "来源: " + sourceWithError(b.sourceCurrent, b.currentError));
        setRow(batteryRows.get(3), Float.isNaN(b.powerW) ? "N/A" : String.format(Locale.US, "%.2f W", b.powerW),
                "来源: " + sourceWithError(b.sourcePower, b.powerError));
        setRow(batteryRows.get(4), Double.isNaN(b.energyWh) ? "N/A"
                        : String.format(Locale.US, "%.4f Wh", b.energyWh),
                "来源: " + b.sourceEnergy);
        String levelText = (b.levelPercent < 0 ? "N/A" : b.levelPercent + "%") + " · " + b.status + " · " + b.plugged;
        setRow(batteryRows.get(5), levelText, "来源: " + sourceWithError(b.sourceLevel, b.levelError));

        // System
        DeviceMonitor.SystemMetric sys = s.system;
        String mem = "N/A";
        if (sys.memTotalKb > 0 && sys.memUsedKb >= 0) {
            mem = String.format(Locale.US, "%.2f / %.2f GB (%.0f%%)", sys.memUsedKb / 1048576.0,
                    sys.memTotalKb / 1048576.0, sys.memUsedKb * 100.0 / sys.memTotalKb);
        }
        setRow(systemRows.get(0), mem, "来源: " + sourceWithError(sys.sourceMem, sys.memError));
        String swap = sys.swapTotalKb <= 0 || sys.swapFreeKb < 0 || sys.swapFreeKb > sys.swapTotalKb
                ? "N/A" : String.format(Locale.US, "%.2f / %.2f GB",
                (sys.swapTotalKb - sys.swapFreeKb) / 1048576.0, sys.swapTotalKb / 1048576.0);
        setRow(systemRows.get(1), swap, "来源: " + sys.sourceMem);
        setRow(systemRows.get(2), sys.thermalLabel, "来源: " + sourceWithError(sys.thermalSource, sys.thermalError));
        setRow(systemRows.get(3), sys.thermalZoneValid + " 有效 / " + sys.thermalZoneCount + " 总数",
                "来源: /sys/class/thermal/thermal_zone*");
        String throttle = sys.throttleEvents + " 次";
        setRow(systemRows.get(4), throttle, "最近: " + sys.lastThrottleEvent + " · 来源: 观测值");
        setRow(systemRows.get(5), formatDuration(sys.uptimeMs), "来源: " + sys.sourceUptime);
        String load = Double.isNaN(sys.load1) ? "N/A"
                : String.format(Locale.US, "%.2f / %.2f / %.2f", sys.load1, sys.load5, sys.load15);
        setRow(systemRows.get(6), load, "来源: " + sourceWithError(sys.sourceLoad, sys.loadError));
        setRow(thermalZonesRow, sys.thermalZoneCount + " 个 zone",
                "来源: /sys/class/thermal/thermal_zone*/temp（禁用/无效/未识别不计入温度汇总）");
        StringBuilder zones = new StringBuilder();
        if (s.thermal != null) {
            for (ThermalSensor sensor : s.thermal.sensors) {
                if (zones.length() > 0) zones.append("\n");
                zones.append(sensor.id).append("  ").append(sensor.type)
                        .append("  [").append(sensor.category).append("]  ")
                        .append(sensor.isValid() ? temp(sensor.tempC) : "N/A")
                        .append("  mode=").append(sensor.mode)
                        .append("  ").append(sensor.status)
                        .append(sensor.reason.length() > 0 ? " (" + sensor.reason + ")" : "");
            }
        }
        setChanged(tvThermalZones, zones.length() == 0 ? "N/A" : zones.toString());
    }

    private static String temp(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "N/A";
        return String.format(Locale.US, "%.1f°C", value);
    }

    private static String pct(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "N/A";
        return String.format(Locale.US, "%.1f%%", value);
    }

    private static String freqKHz(long khz, String error) {
        if (khz <= 0L) return error != null && error.length() > 0
                ? "N/A (" + shortReason(error) + ")" : "N/A";
        if (khz >= 1_000_000L) return String.format(Locale.US, "%.2f GHz", khz / 1_000_000.0);
        return String.format(Locale.US, "%.0f MHz", khz / 1000.0);
    }

    private static String shortReason(String text) {
        if (text == null) return "";
        String s = text.replace('\n', ' ').trim();
        return s.length() > 42 ? s.substring(0, 42) + "…" : s;
    }

    private static String sourceWithError(String source, String error) {
        String s = source == null || source.length() == 0 ? "N/A" : source;
        if (error == null || error.length() == 0) return s;
        if (s.contains(error)) return s;
        return s + " · " + shortReason(error);
    }

    private void requestExport(String format) {
        if (history.isEmpty()) {
            Toast.makeText(this, "暂无监控历史可导出", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("json".equals(format) ? "application/json" : "text/csv");
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        intent.putExtra(Intent.EXTRA_TITLE, "heatup_monitor_" + stamp + ("json".equals(format) ? ".json" : ".csv"));
        try {
            startActivityForResult(intent, "json".equals(format) ? REQUEST_EXPORT_JSON : REQUEST_EXPORT_CSV);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开保存位置选择器: " + t.getClass().getSimpleName(),
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_EXPORT_JSON && requestCode != REQUEST_EXPORT_CSV) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (history.isEmpty()) {
            Toast.makeText(this, "监控历史已丢失，请重新采样后导出", Toast.LENGTH_SHORT).show();
            return;
        }
        final Uri uri = data.getData();
        final String format = requestCode == REQUEST_EXPORT_JSON ? "json" : "csv";
        final List<DeviceMonitor.Snapshot> copy = new ArrayList<DeviceMonitor.Snapshot>(history);
        final DeviceInspector inspector = monitor.getInspector();
        final Context app = getApplicationContext();
        exportExecutor.execute(exportTask(app, uri, format, copy, inspector));
    }

    private static Runnable exportTask(Context app, Uri uri, String format,
                                       List<DeviceMonitor.Snapshot> copy, DeviceInspector inspector) {
        return new Runnable() {
            @Override public void run() {
                export(app, uri, format, copy, inspector);
            }
        };
    }

    private static void export(Context app, Uri uri, String format,
                               List<DeviceMonitor.Snapshot> copy, DeviceInspector inspector) {
        String result;
        try {
            OutputStream stream = app.getContentResolver().openOutputStream(uri, "w");
            if (stream == null) throw new IllegalStateException("无法打开输出流");
            try (Writer out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8))) {
                if ("json".equals(format)) MonitorExporter.writeJson(copy, inspector, out);
                else MonitorExporter.writeCsv(copy, inspector, out);
            }
            result = "已导出 " + copy.size() + " 条监控记录（" + format.toUpperCase(Locale.US) + "）";
        } catch (Exception e) {
            result = "导出失败: " + e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        final String message = result;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static String fmtHz(long hz) {
        if (hz <= 0L) return "N/A";
        return String.format(Locale.US, "%.0f MHz", hz / 1_000_000.0);
    }

    private static String formatDuration(long ms) {
        if (ms < 0L) return "N/A";
        long sec = ms / 1000L;
        long d = sec / 86400L;
        long h = (sec % 86400L) / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (d > 0) return String.format(Locale.US, "%dd %02d:%02d:%02d", d, h, m, s);
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
