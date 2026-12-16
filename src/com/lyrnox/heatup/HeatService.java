package com.lyrnox.heatup;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.util.Locale;

public class HeatService extends Service {
    public static final String ACTION_START = "com.lyrnox.heatup.action.START";
    public static final String ACTION_UPDATE = "com.lyrnox.heatup.action.UPDATE";
    public static final String ACTION_STOP = "com.lyrnox.heatup.action.STOP";

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_NETWORK = "network";
    public static final String EXTRA_VIBRATE = "vibrate";
    public static final String EXTRA_BRIGHTNESS = "brightness";
    public static final String EXTRA_SPEAKER = "speaker";
    public static final String EXTRA_TORCH = "torch";
    public static final String EXTRA_DURATION = "duration";
    public static final String EXTRA_TEMP_LIMIT = "temp_limit";

    private static final String CHANNEL_ID = "heat_running";
    private static final int NOTIFICATION_ID = 1201;
    private static final long TICK_MS = 500L;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private StressEngine engine;
    private ThermalMonitor monitor;
    private PowerManager.WakeLock wakeLock;
    private HeatConfig config;
    private volatile boolean running;
    private long startedAt;
    private int hotCount;
    private int severeCount;
    private long tickCount;
    private String stopReason = "";

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            onTick();
            if (running) {
                handler.postDelayed(this, TICK_MS);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        engine = new StressEngine(this);
        monitor = new ThermalMonitor(this);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            if (running) {
                stopWithReason("已手动停止");
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) && !ACTION_UPDATE.equals(action)) {
            return START_NOT_STICKY;
        }

        HeatConfig newConfig = readConfig(intent);
        if (!running) {
            if (!ACTION_START.equals(action)) {
                return START_NOT_STICKY;
            }
            config = newConfig;
            startedAt = SystemClock.elapsedRealtime();
            running = true;
            stopReason = "";
            hotCount = 0;
            severeCount = 0;
            tickCount = 0;
            HeatState.lastStopReason = "";
            acquireWakeLock();
            startForeground(NOTIFICATION_ID, buildNotification("正在启动升温引擎…"));
            engine.start(config);
            handler.removeCallbacks(tickRunnable);
            handler.post(tickRunnable);
        } else {
            boolean loadChanged = config == null
                    || config.mode != newConfig.mode
                    || config.network != newConfig.network
                    || config.vibrate != newConfig.vibrate
                    || config.speaker != newConfig.speaker
                    || config.torch != newConfig.torch;
            config = newConfig;
            if (loadChanged) {
                engine.start(config);
            }
            onTick();
        }
        return START_NOT_STICKY;
    }

    private void onTick() {
        if (!running || config == null) return;
        ThermalMonitor.Reading reading = monitor.read();
        long elapsed = SystemClock.elapsedRealtime() - startedAt;

        HeatState.Snapshot snapshot = new HeatState.Snapshot();
        snapshot.running = true;
        snapshot.batteryTemp = reading.batteryTemp;
        snapshot.cpuTemp = reading.cpuTemp;
        snapshot.thermalStatus = reading.thermalStatus;
        snapshot.thermalLabel = reading.thermalLabel;
        snapshot.elapsedMs = elapsed;
        snapshot.config = config;
        snapshot.cpuThreads = engine.getCpuThreads();
        snapshot.gpuRequested = engine.isGpuRequested();
        snapshot.gpuActive = engine.isGpuActive();
        snapshot.gpuError = engine.getGpuError();
        snapshot.speakerRequested = engine.isSpeakerRequested();
        snapshot.speakerActive = engine.isSpeakerActive();
        snapshot.torchRequested = engine.isTorchRequested();
        snapshot.torchActive = engine.isTorchActive();
        snapshot.networkBytes = engine.getNetworkBytes();
        snapshot.updatedAt = System.currentTimeMillis();
        HeatState.update(snapshot);

        tickCount++;
        if (tickCount == 1 || tickCount % 4 == 0) {
            updateNotification(reading.batteryTemp, elapsed);
        }

        if (config.durationMin > 0 && elapsed >= config.durationMin * 60000L) {
            stopWithReason("已达到最长运行时间 " + config.durationMin + " 分钟，已自动停止");
            return;
        }

        if (config.tempLimit > 0f && reading.batteryTemp > 0f) {
            if (reading.batteryTemp >= config.tempLimit) {
                hotCount++;
            } else {
                hotCount = 0;
            }
            if (hotCount >= 3) {
                stopWithReason("电池温度达到 " + formatTemp(reading.batteryTemp) + "°C，已自动停止保护");
                return;
            }
        } else {
            hotCount = 0;
        }

        if (reading.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
            severeCount++;
            if (severeCount >= 3) {
                stopWithReason("系统热状态达到「" + reading.thermalLabel + "」，已自动停止保护");
                return;
            }
        } else {
            severeCount = 0;
        }
    }

    private void stopWithReason(String reason) {
        if (!running) {
            stopSelf();
            return;
        }
        stopReason = reason;
        running = false;
        handler.removeCallbacks(tickRunnable);
        stopSelf();
    }

    private HeatConfig readConfig(Intent intent) {
        int mode = intent.getIntExtra(EXTRA_MODE, HeatConfig.MODE_FAST);
        boolean network = intent.getBooleanExtra(EXTRA_NETWORK, false);
        boolean vibrate = intent.getBooleanExtra(EXTRA_VIBRATE, true);
        boolean brightness = intent.getBooleanExtra(EXTRA_BRIGHTNESS, true);
        boolean speaker = intent.getBooleanExtra(EXTRA_SPEAKER, false);
        boolean torch = intent.getBooleanExtra(EXTRA_TORCH, false);
        int duration = intent.getIntExtra(EXTRA_DURATION, 10);
        float tempLimit = intent.getFloatExtra(EXTRA_TEMP_LIMIT, 45f);
        return new HeatConfig(mode, network, vibrate, brightness, speaker, torch, duration, tempLimit);
    }

    private void updateNotification(float batteryTemp, long elapsed) {
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        StringBuilder text = new StringBuilder();
        text.append("电池 ").append(formatTemp(batteryTemp)).append("°C");
        text.append(" · 已运行 ").append(formatElapsed(elapsed));
        if (config != null && config.network) {
            text.append(" · 网络 ").append(formatBytes(engine.getNetworkBytes()));
        }
        try {
            manager.notify(NOTIFICATION_ID, buildNotification(text.toString()));
        } catch (Throwable ignored) {
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPending = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIntent = new Intent(this, HeatService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        builder.setSmallIcon(R.drawable.ic_stat_heat)
                .setContentTitle("速热运行中 · " + (config == null ? "极速" : HeatConfig.modeName(config.mode)))
                .setContentText(text)
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(R.drawable.ic_stat_heat, "停止升温", stopPending);
        if (Build.VERSION.SDK_INT >= 21) {
            builder.setColor(0xFFFF6A2A);
        }
        return builder.build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "速热运行状态", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("显示升温进度、电池温度和停止按钮");
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(channel);
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HeatUp:stress");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
        wakeLock = null;
    }

    private static String formatTemp(float temp) {
        if (temp <= 0f) return "--";
        return String.format(Locale.US, "%.1f", temp);
    }

    private static String formatElapsed(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    private static String formatBytes(long value) {
        if (value < 1024L) return value + " B";
        if (value < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", value / 1024.0);
        return String.format(Locale.US, "%.1f MB", value / 1048576.0);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tickRunnable);
        boolean wasRunning = running;
        running = false;
        if (engine != null) {
            try {
                engine.stop();
            } catch (Throwable ignored) {
            }
        }
        releaseWakeLock();
        String reason = (stopReason == null || stopReason.length() == 0) ? "已手动停止" : stopReason;
        if (wasRunning || (stopReason != null && stopReason.length() > 0)) {
            HeatState.setStopped(reason);
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            try {
                manager.cancel(NOTIFICATION_ID);
            } catch (Throwable ignored) {
            }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
