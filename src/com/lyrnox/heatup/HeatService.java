package com.lyrnox.heatup;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.Locale;

public class HeatService extends Service {
    public static final String ACTION_START = "com.lyrnox.heatup.action.START";
    public static final String ACTION_UPDATE = "com.lyrnox.heatup.action.UPDATE";
    public static final String ACTION_STOP = "com.lyrnox.heatup.action.STOP";

    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_CPU = "cpu";
    public static final String EXTRA_GPU = "gpu";
    public static final String EXTRA_NETWORK = "network";
    public static final String EXTRA_VIBRATE = "vibrate";
    public static final String EXTRA_BRIGHTNESS = "brightness";
    public static final String EXTRA_SPEAKER = "speaker";
    public static final String EXTRA_TORCH = "torch";
    public static final String EXTRA_INTENSITY = "intensity";
    public static final String EXTRA_ROOT = "root";
    public static final String EXTRA_DURATION = "duration";
    public static final String EXTRA_TEMP_LIMIT = "temp_limit";

    private static final String CHANNEL_ID = "heat_running";
    private static final int NOTIFICATION_ID = 1201;
    private static final long TICK_MS = 500L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private HandlerThread workerThread;
    private Handler workerHandler;

    private StressEngine engine;
    private ThermalMonitor monitor;
    private PerformanceController performance;
    private PowerManager.WakeLock wakeLock;

    private volatile HeatConfig config;
    private volatile boolean running;
    private volatile boolean cleanupDone;
    private volatile boolean rootRequested;
    private volatile boolean rootActive;
    private volatile String rootError = "";
    private volatile String rootMessage = "";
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
            if (running && workerHandler != null) {
                workerHandler.postDelayed(this, TICK_MS);
            }
        }
    };

    private final Runnable stopUiRunnable = new Runnable() {
        @Override
        public void run() {
            if (running || !cleanupDone) return;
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
            stopSelf();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        engine = new StressEngine(this);
        monitor = new ThermalMonitor(this);
        performance = new PerformanceController(this);
        workerThread = new HandlerThread("HeatWorker");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            requestStop("已手动停止");
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) && !ACTION_UPDATE.equals(action)) {
            return START_NOT_STICKY;
        }
        final HeatConfig newConfig = readConfig(intent);
        if (!running) {
            if (!ACTION_START.equals(action)) {
                return START_NOT_STICKY;
            }
            config = newConfig;
            startedAt = SystemClock.elapsedRealtime();
            running = true;
            cleanupDone = false;
            stopReason = "";
            hotCount = 0;
            severeCount = 0;
            tickCount = 0;
            rootRequested = newConfig.rootBoost;
            rootActive = false;
            rootError = "";
            rootMessage = "";
            HeatState.lastStopReason = "";
            Log.i("HeatUpService", "start mode=" + newConfig.mode + " root=" + newConfig.rootBoost
                    + " cpu=" + newConfig.cpuEnabled + " gpu=" + newConfig.gpuEnabled
                    + " net=" + newConfig.network + " intensity=" + newConfig.intensityPercent);
            acquireWakeLock();
            startForegroundCompat(buildNotification("正在启动升温引擎…"));
            if (workerHandler != null) {
                workerHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        startEngineOnWorker();
                    }
                });
            }
        } else {
            config = newConfig;
            if (workerHandler != null) {
                workerHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        updateConfigOnWorker(newConfig);
                    }
                });
            }
        }
        return START_NOT_STICKY;
    }

    private void startEngineOnWorker() {
        cleanupDone = false;
        if (!running) return;
        try {
            RootController.Result rec = RecoveryManager.recoverBlocking(this);
            if (!rec.success) {
                rootError = rec.message;
                rootActive = false;
                Log.w("HeatUpService", "recovery pending: " + rec.message);
            } else if (!rootRequested) {
                rootError = "";
            }
        } catch (Throwable t) {
            rootError = t.getClass().getSimpleName() + ": " + t.getMessage();
            Log.w("HeatUpService", "recovery exception: " + rootError);
        }
        if (!running) return;
        engine.applyConfig(config);
        if (!running) return;
        applyRootIfNeeded(config);
        if (!running) return;
        if (workerHandler != null) {
            workerHandler.removeCallbacks(tickRunnable);
            workerHandler.post(tickRunnable);
        }
    }

    private void updateConfigOnWorker(HeatConfig newConfig) {
        if (!running) return;
        engine.applyConfig(newConfig);
        if (newConfig.rootBoost) {
            if (!rootRequested && !rootActive) applyRootIfNeeded(newConfig);
        } else {
            restoreRootIfNeeded();
        }
        rootRequested = newConfig.rootBoost;
    }

    private void applyRootIfNeeded(HeatConfig cfg) {
        if (cfg == null || !cfg.rootBoost) return;
        rootRequested = true;
        RootController.resetRootCache();
        RootController.Result r = performance.apply(android.os.Process.myPid());
        rootActive = r.success;
        rootError = r.success ? "" : r.message;
        rootMessage = r.message;
    }

    private void restoreRootIfNeeded() {
        if (rootActive || performance.isActive() || RootStateManager.needsRecovery(this)) {
            RootController.Result r = performance.restore();
            if (!r.success) {
                rootError = r.message;
                rootMessage = r.message;
            }
        }
        rootActive = performance.isActive();
        rootRequested = false;
    }

    private void onTick() {
        if (!running || config == null) return;
        ThermalMonitor.Reading reading;
        try {
            reading = monitor.read();
        } catch (Throwable t) {
            Log.w("HeatUpService", "thermal read failed: " + t.getClass().getSimpleName());
            reading = new ThermalMonitor.Reading();
        }
        long elapsed = SystemClock.elapsedRealtime() - startedAt;

        HeatState.Snapshot snapshot = new HeatState.Snapshot();
        snapshot.running = true;
        snapshot.batteryTemp = reading.batteryTemp;
        snapshot.cpuTemp = reading.cpuTemp;
        snapshot.gpuTemp = reading.gpuTemp;
        snapshot.thermalStatus = reading.thermalStatus;
        snapshot.thermalLabel = reading.thermalLabel;
        snapshot.elapsedMs = elapsed;
        snapshot.config = config;
        snapshot.cpuThreads = engine.getCpuThreads();
        snapshot.cpuDutyPercent = engine.getCpuDutyPercent();
        snapshot.gpuRequested = engine.isGpuRequested();
        snapshot.gpuActive = engine.isGpuActive();
        snapshot.gpuError = engine.getGpuError();
        snapshot.gpuFps = engine.getGpuFps();
        snapshot.gpuFrames = engine.getGpuFrameCount();
        snapshot.networkBytes = engine.getNetworkBytes();
        snapshot.networkMaxBytes = engine.getNetworkMaxBytes();
        snapshot.networkSpeedBps = engine.getNetworkSpeedBps();
        snapshot.networkLimitReached = engine.isNetworkLimitReached();
        snapshot.vibrateRequested = engine.isVibrateRequested();
        snapshot.vibrateActive = engine.isVibrateActive();
        snapshot.speakerRequested = engine.isSpeakerRequested();
        snapshot.speakerActive = engine.isSpeakerActive();
        snapshot.torchRequested = engine.isTorchRequested();
        snapshot.torchActive = engine.isTorchActive();
        snapshot.rootRequested = rootRequested;
        snapshot.rootActive = rootActive;
        snapshot.rootError = rootError;
        snapshot.rootMessage = rootMessage;
        snapshot.modules = engine.getModuleInfos();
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
        if (config.tempLimit > 0f && !Float.isNaN(reading.batteryTemp)) {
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

    private void requestStop(String reason) {
        if (!running) {
            if (cleanupDone) mainHandler.post(stopUiRunnable);
            return;
        }
        if (stopReason == null || stopReason.length() == 0) stopReason = reason;
        running = false;
        if (workerHandler != null) {
            workerHandler.removeCallbacks(tickRunnable);
            workerHandler.post(new Runnable() {
                @Override
                public void run() {
                    String why = stopReason == null || stopReason.length() == 0 ? "已手动停止" : stopReason;
                    cleanupOnWorker(why);
                }
            });
        } else {
            cleanupSynchronously("已手动停止");
            if (cleanupDone) mainHandler.post(stopUiRunnable);
        }
    }

    private void stopWithReason(String reason) {
        if (!running) return;
        stopReason = reason;
        running = false;
        if (workerHandler != null) {
            workerHandler.removeCallbacks(tickRunnable);
        }
        cleanupOnWorker(reason);
    }

    private void cleanupOnWorker(String reason) {
        if (cleanupDone) return;
        cleanupDone = true;
        running = false;
        Log.i("HeatUpService", "cleanup reason=" + reason + " rootActive=" + rootActive
                + " rootError=" + rootError);
        if (workerHandler != null) workerHandler.removeCallbacks(tickRunnable);
        try {
            engine.stop();
        } catch (Throwable ignored) {
        }
        try {
            if (rootActive || performance.isActive() || RootStateManager.needsRecovery(this)) {
                RootController.Result r = performance.restore();
                if (!r.success) {
                    rootError = r.message;
                    rootMessage = r.message;
                }
            }
        } catch (Throwable t) {
            rootError = t.getClass().getSimpleName();
            Log.w("HeatUpService", "root restore exception: " + rootError);
        }
        rootActive = performance.isActive();
        if (!running) {
            rootRequested = false;
            releaseWakeLock();
            HeatState.setStopped(reason);
            mainHandler.post(stopUiRunnable);
        } else {
            // A new start request arrived while the old cleanup was running.
            rootRequested = config != null && config.rootBoost;
        }
    }

    private void cleanupSynchronously(String reason) {
        cleanupOnWorker(reason);
    }

    private HeatConfig readConfig(Intent intent) {
        int mode = intent.getIntExtra(EXTRA_MODE, HeatConfig.MODE_FAST);
        boolean cpu = intent.getBooleanExtra(EXTRA_CPU, true);
        boolean gpu = intent.getBooleanExtra(EXTRA_GPU, HeatConfig.clampMode(mode) != HeatConfig.MODE_GENTLE);
        boolean network = intent.getBooleanExtra(EXTRA_NETWORK, false);
        boolean vibrate = intent.getBooleanExtra(EXTRA_VIBRATE, true);
        boolean brightness = intent.getBooleanExtra(EXTRA_BRIGHTNESS, true);
        boolean speaker = intent.getBooleanExtra(EXTRA_SPEAKER, false);
        boolean torch = intent.getBooleanExtra(EXTRA_TORCH, false);
        int intensity = intent.getIntExtra(EXTRA_INTENSITY, 100);
        boolean root = intent.getBooleanExtra(EXTRA_ROOT, false);
        int duration = intent.getIntExtra(EXTRA_DURATION, 10);
        float tempLimit = intent.getFloatExtra(EXTRA_TEMP_LIMIT, 45f);
        return new HeatConfig(mode, cpu, gpu, network, vibrate, brightness, speaker, torch,
                intensity, root, duration, tempLimit);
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
        builder.setColor(0xFFFF6A2A);
        return builder.build();
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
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
            if (!wakeLock.isHeld()) wakeLock.acquire();
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {
        }
        wakeLock = null;
    }

    private static String formatTemp(float temp) {
        if (Float.isNaN(temp) || temp <= 0f) return "--";
        return String.format(Locale.US, "%.1f", temp);
    }

    private static String formatElapsed(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    private static String formatBytes(long value) {
        if (value < 1024L) return value + " B";
        if (value < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", value / 1024.0);
        return String.format(Locale.US, "%.1f MB", value / 1048576.0);
    }

    @Override
    public void onDestroy() {
        if (workerHandler != null) workerHandler.removeCallbacks(tickRunnable);
        if (!cleanupDone) {
            running = false;
            final String reason = stopReason == null || stopReason.length() == 0 ? "已手动停止" : stopReason;
            if (workerHandler != null && workerThread != null && workerThread.isAlive()) {
                workerHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        cleanupOnWorker(reason);
                    }
                });
            } else {
                cleanupOnWorker(reason);
            }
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
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
