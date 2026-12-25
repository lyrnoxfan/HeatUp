package com.lyrnox.heatup;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements HeatState.Listener {
    private static final String PREFS = "heat_prefs";
    private static final String KEY_MODE = "mode";
    private static final String KEY_CPU = "cpu";
    private static final String KEY_GPU = "gpu";
    private static final String KEY_NETWORK = "network";
    private static final String KEY_VIBRATE = "vibrate";
    private static final String KEY_BRIGHT = "brightness";
    private static final String KEY_SPEAKER = "speaker";
    private static final String KEY_TORCH = "torch";
    private static final String KEY_DURATION = "duration";
    private static final String KEY_GUARD = "guard_progress";
    private static final String KEY_INTENSITY = "intensity";
    private static final String KEY_ROOT = "root_boost";
    private static final int REQUEST_NOTIFICATIONS = 1001;
    private static final int MAX_HISTORY = 60;

    private SharedPreferences prefs;
    private ThermalMonitor previewMonitor;
    private ExecutorService previewExecutor;
    private volatile boolean previewPending;
    private final Runnable previewTick = new Runnable() {
        @Override public void run() {
            if (!listenerRegistered || HeatState.current.running) return;
            refreshPreviewAsync();
            gauge.postDelayed(this, 5000L);
        }
    };

    private HeatGaugeView gauge;
    private SparklineView spark;
    private TextView tvStatus;
    private TextView tvModules;
    private TextView tvCpuTemp;
    private TextView tvThermal;
    private TextView tvElapsed;
    private TextView tvDurationValue;
    private TextView tvTempGuard;
    private TextView tvBanner;
    private TextView tvRootStatus;
    private TextView btnStart;
    private Switch swNetwork;
    private Switch swCpu;
    private Switch swGpu;
    private Switch swVibrate;
    private Switch swBright;
    private Switch swSpeaker;
    private Switch swTorch;
    private Switch swRoot;
    private SeekBar seekTemp;
    private SeekBar seekIntensity;
    private TextView tvIntensity;
    private View heatOverlay;
    private TextView tvOverlayTemp;
    private TextView tvOverlayStatus;
    private TextView btnOverlayHide;
    private TextView btnOverlayStop;

    private LinearLayout modeGentle;
    private LinearLayout modeFast;
    private LinearLayout modeExtreme;
    private TextView modeGentleTitle;
    private TextView modeFastTitle;
    private TextView modeExtremeTitle;
    private TextView modeGentleTag;
    private TextView modeFastTag;
    private TextView modeExtremeTag;

    private TextView chipDur5;
    private TextView chipDur10;
    private TextView chipDur20;
    private TextView chipDurUnlimited;
    private TextView tabHeat;
    private TextView tabMonitor;
    private TextView tabBenchmark;

    private int selectedMode = HeatConfig.MODE_FAST;
    private int durationMin = 10;
    private int guardProgress = 5;
    private int intensityPercent = 100;
    private boolean suppressUpdates;
    private boolean lastRunning;
    private boolean listenerRegistered;
    private boolean overlayDismissed;
    private final ArrayList<Float> history = new ArrayList<Float>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(0xFF0B0807);
        window.setNavigationBarColor(0xFF0B0807);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        previewMonitor = new ThermalMonitor(this);
        previewExecutor = Executors.newSingleThreadExecutor();
        bindViews();

        suppressUpdates = true;
        loadPrefs();
        suppressUpdates = false;

        setupListeners();
        spark.setSamples(history);
        recoverRootAsync();
    }

    private void recoverRootAsync() {
        if (HeatState.current.running || !RootStateManager.needsRecovery(getApplicationContext())) return;
        final android.content.Context app = getApplicationContext();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    RecoveryManager.recoverIfIdle(app);
                } catch (Throwable ignored) {
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (listenerRegistered && !isFinishing() && !isDestroyed() && !HeatState.current.running) {
                            syncFromState();
                        }
                    }
                });
            }
        }, "HeatRootRecoverUi");
        t.setDaemon(true);
        t.start();
    }

    private void bindViews() {
        gauge = (HeatGaugeView) findViewById(R.id.gauge);
        spark = (SparklineView) findViewById(R.id.spark);
        tvStatus = (TextView) findViewById(R.id.tvStatus);
        tvModules = (TextView) findViewById(R.id.tvModules);
        tvCpuTemp = (TextView) findViewById(R.id.tvCpuTemp);
        tvThermal = (TextView) findViewById(R.id.tvThermal);
        tvElapsed = (TextView) findViewById(R.id.tvElapsed);
        tvDurationValue = (TextView) findViewById(R.id.tvDurationValue);
        tvTempGuard = (TextView) findViewById(R.id.tvTempGuard);
        tvBanner = (TextView) findViewById(R.id.tvBanner);
        tvRootStatus = (TextView) findViewById(R.id.tvRootStatus);
        btnStart = (TextView) findViewById(R.id.btnStart);
        swNetwork = (Switch) findViewById(R.id.swNetwork);
        swCpu = (Switch) findViewById(R.id.swCpu);
        swGpu = (Switch) findViewById(R.id.swGpu);
        swVibrate = (Switch) findViewById(R.id.swVibrate);
        swBright = (Switch) findViewById(R.id.swBright);
        swSpeaker = (Switch) findViewById(R.id.swSpeaker);
        swTorch = (Switch) findViewById(R.id.swTorch);
        swRoot = (Switch) findViewById(R.id.swRoot);
        seekTemp = (SeekBar) findViewById(R.id.seekTemp);
        seekIntensity = (SeekBar) findViewById(R.id.seekIntensity);
        tvIntensity = (TextView) findViewById(R.id.tvIntensity);
        heatOverlay = findViewById(R.id.heatOverlay);
        tvOverlayTemp = (TextView) findViewById(R.id.tvOverlayTemp);
        tvOverlayStatus = (TextView) findViewById(R.id.tvOverlayStatus);
        btnOverlayHide = (TextView) findViewById(R.id.btnOverlayHide);
        btnOverlayStop = (TextView) findViewById(R.id.btnOverlayStop);

        modeGentle = (LinearLayout) findViewById(R.id.modeGentle);
        modeFast = (LinearLayout) findViewById(R.id.modeFast);
        modeExtreme = (LinearLayout) findViewById(R.id.modeExtreme);
        modeGentleTitle = (TextView) findViewById(R.id.modeGentleTitle);
        modeFastTitle = (TextView) findViewById(R.id.modeFastTitle);
        modeExtremeTitle = (TextView) findViewById(R.id.modeExtremeTitle);
        modeGentleTag = (TextView) findViewById(R.id.modeGentleTag);
        modeFastTag = (TextView) findViewById(R.id.modeFastTag);
        modeExtremeTag = (TextView) findViewById(R.id.modeExtremeTag);

        chipDur5 = (TextView) findViewById(R.id.chipDur5);
        chipDur10 = (TextView) findViewById(R.id.chipDur10);
        chipDur20 = (TextView) findViewById(R.id.chipDur20);
        chipDurUnlimited = (TextView) findViewById(R.id.chipDurUnlimited);
        tabHeat = (TextView) findViewById(R.id.tabHeat);
        tabMonitor = (TextView) findViewById(R.id.tabMonitor);
        tabBenchmark = (TextView) findViewById(R.id.tabBenchmark);
    }

    private void loadPrefs() {
        selectedMode = HeatConfig.clampMode(prefs.getInt(KEY_MODE, HeatConfig.MODE_FAST));
        durationMin = prefs.getInt(KEY_DURATION, 10);
        if (durationMin != 0 && durationMin != 5 && durationMin != 10 && durationMin != 20) {
            durationMin = 10;
        }
        guardProgress = Math.max(0, Math.min(11, prefs.getInt(KEY_GUARD, 5)));
        intensityPercent = Math.max(30, Math.min(100, prefs.getInt(KEY_INTENSITY, 100)));
        swCpu.setChecked(prefs.getBoolean(KEY_CPU, true));
        swGpu.setChecked(prefs.getBoolean(KEY_GPU, selectedMode != HeatConfig.MODE_GENTLE));
        swNetwork.setChecked(prefs.getBoolean(KEY_NETWORK, false));
        swVibrate.setChecked(prefs.getBoolean(KEY_VIBRATE, true));
        swBright.setChecked(prefs.getBoolean(KEY_BRIGHT, true));
        swSpeaker.setChecked(prefs.getBoolean(KEY_SPEAKER, false));
        swTorch.setChecked(prefs.getBoolean(KEY_TORCH, false));
        swRoot.setChecked(prefs.getBoolean(KEY_ROOT, false));
        seekTemp.setProgress(guardProgress);
        seekIntensity.setProgress(intensityPercent - 30);
        updateIntensityLabel();
        updateModeCards();
        updateDurationChips();
        updateGuardLabel();
    }

    private void setupListeners() {
        modeGentle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMode(HeatConfig.MODE_GENTLE);
            }
        });
        modeFast.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMode(HeatConfig.MODE_FAST);
            }
        });
        modeExtreme.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectMode(HeatConfig.MODE_EXTREME);
            }
        });

        bindSwitchRow(R.id.rowNetwork, swNetwork, "网络负载，无流量上限");
        bindSwitchRow(R.id.rowCpu, swCpu, "CPU 负载");
        bindSwitchRow(R.id.rowGpu, swGpu, "GPU 负载");
        bindSwitchRow(R.id.rowRoot, swRoot, "Root 性能模式");
        bindSwitchRow(R.id.rowVibrate, swVibrate, "振动负载");
        bindSwitchRow(R.id.rowBright, swBright, "强光屏幕");
        bindSwitchRow(R.id.rowSpeaker, swSpeaker, "扬声器负载，最大音量");
        bindSwitchRow(R.id.rowTorch, swTorch, "闪光灯负载");

        android.widget.CompoundButton.OnCheckedChangeListener switchListener =
                new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (suppressUpdates) return;
                onConfigChanged();
            }
        };
        swNetwork.setOnCheckedChangeListener(switchListener);
        swCpu.setOnCheckedChangeListener(switchListener);
        swGpu.setOnCheckedChangeListener(switchListener);
        swVibrate.setOnCheckedChangeListener(switchListener);
        swBright.setOnCheckedChangeListener(switchListener);
        swSpeaker.setOnCheckedChangeListener(switchListener);
        swTorch.setOnCheckedChangeListener(switchListener);
        swRoot.setOnCheckedChangeListener(switchListener);

        chipDur5.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectDuration(5);
            }
        });
        chipDur10.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectDuration(10);
            }
        });
        chipDur20.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectDuration(20);
            }
        });
        chipDurUnlimited.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectDuration(0);
            }
        });

        seekTemp.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                guardProgress = Math.max(0, Math.min(11, progress));
                updateGuardLabel();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                guardProgress = Math.max(0, Math.min(11, seekBar.getProgress()));
                updateGuardLabel();
                onConfigChanged();
            }
        });

        seekIntensity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                intensityPercent = Math.max(30, Math.min(100, 30 + progress));
                updateIntensityLabel();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                intensityPercent = Math.max(30, Math.min(100, 30 + seekBar.getProgress()));
                updateIntensityLabel();
                onConfigChanged();
            }
        });

        tabHeat.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
            }
        });
        tabMonitor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, MonitorActivity.class));
            }
        });
        tabBenchmark.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, BenchmarkActivity.class));
            }
        });

        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (HeatState.current.running) {
                    stopHeat();
                } else {
                    overlayDismissed = false;
                    startHeat();
                }
            }
        });

        btnOverlayHide.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                overlayDismissed = true;
                updateUi(HeatState.current);
            }
        });
        View.OnClickListener stopClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopHeat();
            }
        };
        btnOverlayStop.setOnClickListener(stopClick);
        tvStatus.setOnClickListener(stopClick);
    }

    private void bindSwitchRow(int row, final Switch toggle, String label) {
        toggle.setContentDescription(label);
        findViewById(row).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (toggle.isEnabled()) toggle.toggle();
            }
        });
    }

    private void selectMode(int mode) {
        selectedMode = HeatConfig.clampMode(mode);
        suppressUpdates = true;
        swCpu.setChecked(true);
        swGpu.setChecked(selectedMode != HeatConfig.MODE_GENTLE);
        suppressUpdates = false;
        updateModeCards();
        onConfigChanged();
    }

    private void selectDuration(int minutes) {
        durationMin = minutes;
        updateDurationChips();
        onConfigChanged();
    }

    private void updateModeCards() {
        swGpu.setEnabled(selectedMode != HeatConfig.MODE_GENTLE);
        findViewById(R.id.rowGpu).setAlpha(swGpu.isEnabled() ? 1f : 0.55f);
        styleModeCard(modeGentle, modeGentleTitle, modeGentleTag, selectedMode == HeatConfig.MODE_GENTLE);
        styleModeCard(modeFast, modeFastTitle, modeFastTag, selectedMode == HeatConfig.MODE_FAST);
        styleModeCard(modeExtreme, modeExtremeTitle, modeExtremeTag, selectedMode == HeatConfig.MODE_EXTREME);
    }

    private void styleModeCard(LinearLayout card, TextView title, TextView tag, boolean selected) {
        card.setSelected(selected);
        card.setBackgroundResource(selected ? R.drawable.bg_mode_selected : R.drawable.bg_mode);
        title.setTextColor(getColor(selected ? R.color.accent_light : R.color.text));
        tag.setTextColor(getColor(selected ? R.color.accent : R.color.muted2));
    }

    private void updateDurationChips() {
        styleChip(chipDur5, durationMin == 5);
        styleChip(chipDur10, durationMin == 10);
        styleChip(chipDur20, durationMin == 20);
        styleChip(chipDurUnlimited, durationMin == 0);
        tvDurationValue.setText(durationMin == 0 ? "不限时" : durationMin + " 分钟");
    }

    private void styleChip(TextView chip, boolean selected) {
        chip.setSelected(selected);
        chip.setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
        chip.setTextColor(getColor(selected ? R.color.accent_light : R.color.muted));
        chip.setTypeface(Typeface.create("sans-serif", selected ? Typeface.BOLD : Typeface.NORMAL));
    }

    private void updateGuardLabel() {
        if (guardProgress >= 11) {
            tvTempGuard.setText("已关闭");
            tvTempGuard.setTextColor(getColor(R.color.bad));
        } else {
            tvTempGuard.setText((40 + guardProgress) + "°C");
            tvTempGuard.setTextColor(getColor(R.color.accent_light));
        }
    }

    private void updateIntensityLabel() {
        tvIntensity.setText(intensityPercent + "%");
    }

    private HeatConfig currentConfigFromUi() {
        float tempLimit = guardProgress >= 11 ? 0f : (40f + guardProgress);
        return new HeatConfig(selectedMode, swCpu.isChecked(), swGpu.isChecked(),
                swNetwork.isChecked(), swVibrate.isChecked(), swBright.isChecked(),
                swSpeaker.isChecked(), swTorch.isChecked(), intensityPercent,
                swRoot.isChecked(), durationMin, tempLimit);
    }

    private void applyConfigToUi(HeatConfig cfg) {
        selectedMode = HeatConfig.clampMode(cfg.mode);
        durationMin = cfg.durationMin;
        if (cfg.tempLimit <= 0f) {
            guardProgress = 11;
        } else {
            guardProgress = Math.max(0, Math.min(10, Math.round(cfg.tempLimit) - 40));
        }
        swNetwork.setChecked(cfg.network);
        swCpu.setChecked(cfg.cpuEnabled);
        swGpu.setChecked(cfg.gpuEnabled);
        swVibrate.setChecked(cfg.vibrate);
        swBright.setChecked(cfg.maxBrightness);
        swSpeaker.setChecked(cfg.speaker);
        swTorch.setChecked(cfg.torch);
        swRoot.setChecked(cfg.rootBoost);
        intensityPercent = Math.max(30, Math.min(100, cfg.intensityPercent));
        seekIntensity.setProgress(intensityPercent - 30);
        updateIntensityLabel();
        seekTemp.setProgress(guardProgress);
        updateModeCards();
        updateDurationChips();
        updateGuardLabel();
    }

    private static boolean sameConfig(HeatConfig a, HeatConfig b) {
        if (a == null || b == null) return false;
        return a.mode == b.mode
                && a.cpuEnabled == b.cpuEnabled
                && a.gpuEnabled == b.gpuEnabled
                && a.network == b.network
                && a.vibrate == b.vibrate
                && a.maxBrightness == b.maxBrightness
                && a.speaker == b.speaker
                && a.torch == b.torch
                && a.intensityPercent == b.intensityPercent
                && a.rootBoost == b.rootBoost
                && a.durationMin == b.durationMin
                && Math.abs(a.tempLimit - b.tempLimit) < 0.01f;
    }

    private void savePrefs(HeatConfig cfg) {
        prefs.edit()
                .putInt(KEY_MODE, cfg.mode)
                .putBoolean(KEY_CPU, cfg.cpuEnabled)
                .putBoolean(KEY_GPU, cfg.gpuEnabled)
                .putBoolean(KEY_NETWORK, cfg.network)
                .putBoolean(KEY_VIBRATE, cfg.vibrate)
                .putBoolean(KEY_BRIGHT, cfg.maxBrightness)
                .putBoolean(KEY_SPEAKER, cfg.speaker)
                .putBoolean(KEY_TORCH, cfg.torch)
                .putInt(KEY_DURATION, cfg.durationMin)
                .putInt(KEY_GUARD, guardProgress)
                .putInt(KEY_INTENSITY, cfg.intensityPercent)
                .putBoolean(KEY_ROOT, cfg.rootBoost)
                .apply();
    }

    private void onConfigChanged() {
        if (suppressUpdates) return;
        HeatConfig cfg = currentConfigFromUi();
        savePrefs(cfg);
        boolean running = HeatState.current.running;
        HeatConfig old = HeatState.current.config;
        if (cfg.maxBrightness && (old == null || !old.maxBrightness)) {
            overlayDismissed = false;
        }
        if (running && !HeatState.current.stopping) {
            Intent intent = new Intent(this, HeatService.class);
            intent.setAction(HeatService.ACTION_UPDATE);
            putConfig(intent, cfg);
            try {
                startService(intent);
            } catch (RuntimeException failure) {
                Toast.makeText(this, "配置更新失败，请重试", Toast.LENGTH_SHORT).show();
                syncFromState();
                return;
            }
        }
        applyWindowForState(running && !HeatState.current.starting && !HeatState.current.stopping, cfg);
        if (!running) {
            updateUi(HeatState.current);
        }
    }

    private void stopHeat() {
        if (!HeatState.current.running || HeatState.current.stopping) return;
        try {
            startService(new Intent(this, HeatService.class).setAction(HeatService.ACTION_STOP));
        } catch (RuntimeException e) {
            stopService(new Intent(this, HeatService.class));
        }
    }

    private void startHeat() {
        final HeatConfig cfg = currentConfigFromUi();
        if (!cfg.hasLoad()) {
            Toast.makeText(this, "请至少启用一个负载模块", Toast.LENGTH_SHORT).show();
            return;
        }
        savePrefs(cfg);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
        }
        Intent intent = new Intent(this, HeatService.class);
        intent.setAction(HeatService.ACTION_START);
        putConfig(intent, cfg);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Throwable t) {
            tvBanner.setText("启动失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
            tvBanner.setVisibility(View.VISIBLE);
        }
    }

    private static void putConfig(Intent intent, HeatConfig cfg) {
        intent.putExtra(HeatService.EXTRA_MODE, cfg.mode);
        intent.putExtra(HeatService.EXTRA_CPU, cfg.cpuEnabled);
        intent.putExtra(HeatService.EXTRA_GPU, cfg.gpuEnabled);
        intent.putExtra(HeatService.EXTRA_NETWORK, cfg.network);
        intent.putExtra(HeatService.EXTRA_VIBRATE, cfg.vibrate);
        intent.putExtra(HeatService.EXTRA_BRIGHTNESS, cfg.maxBrightness);
        intent.putExtra(HeatService.EXTRA_SPEAKER, cfg.speaker);
        intent.putExtra(HeatService.EXTRA_TORCH, cfg.torch);
        intent.putExtra(HeatService.EXTRA_INTENSITY, cfg.intensityPercent);
        intent.putExtra(HeatService.EXTRA_ROOT, cfg.rootBoost);
        intent.putExtra(HeatService.EXTRA_DURATION, cfg.durationMin);
        intent.putExtra(HeatService.EXTRA_TEMP_LIMIT, cfg.tempLimit);
    }

    private void syncFromState() {
        HeatState.Snapshot s = HeatState.current;
        if (s.running && s.config != null && !sameConfig(currentConfigFromUi(), s.config)) {
            suppressUpdates = true;
            applyConfigToUi(s.config);
            suppressUpdates = false;
        }
        gauge.removeCallbacks(previewTick);
        if (!s.running) previewTick.run();
        lastRunning = s.running;
        updateUi(s);
    }

    private void refreshPreviewAsync() {
        if (previewPending || isFinishing() || isDestroyed()) return;
        previewPending = true;
        final ThermalMonitor monitor = previewMonitor;
        previewExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final ThermalMonitor.Reading reading;
                try {
                    reading = monitor.readSummary();
                } catch (Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            previewPending = false;
                        }
                    });
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        previewPending = false;
                        if (!listenerRegistered || isFinishing() || isDestroyed()) return;
                        HeatState.Snapshot current = HeatState.current;
                        if (current.running) return;
                        current.batteryTemp = reading.batteryTemp;
                        current.cpuTemp = reading.cpuTemp;
                        current.gpuTemp = reading.gpuTemp;
                        current.thermalStatus = reading.thermalStatus;
                        current.thermalLabel = reading.thermalLabel;
                        updateUi(current);
                    }
                });
            }
        });
    }

    private void updateUi(HeatState.Snapshot s) {
        boolean running = s.running;
        HeatConfig cfg = (running && s.config != null) ? s.config : currentConfigFromUi();

        boolean active = running && !s.starting && !s.stopping;
        tvStatus.setText(s.stopping ? "停止中…" : s.starting ? "取消启动" : active ? "停止升温" : "待机");
        tvStatus.setClickable(running && !s.stopping);
        tvStatus.setFocusable(running && !s.stopping);
        tvStatus.setBackgroundResource(running ? R.drawable.bg_status_running : R.drawable.bg_chip);
        tvStatus.setTextColor(getColor(running ? R.color.accent_light : R.color.muted));

        boolean showOverlay = active && cfg.maxBrightness && !overlayDismissed;
        gauge.setData(s.batteryTemp, active && !showOverlay);

        if (s.cpuTemp > 0f) {
            tvCpuTemp.setText(String.format(Locale.US, "%.1f°C", s.cpuTemp));
            if (s.cpuTemp >= 60f) {
                tvCpuTemp.setTextColor(getColor(R.color.bad));
            } else if (s.cpuTemp >= 48f) {
                tvCpuTemp.setTextColor(getColor(R.color.accent_light));
            } else {
                tvCpuTemp.setTextColor(getColor(R.color.text));
            }
        } else {
            tvCpuTemp.setText("--");
            tvCpuTemp.setTextColor(getColor(R.color.muted));
        }

        tvThermal.setText(s.thermalLabel == null ? "N/A" : s.thermalLabel);
        if (s.thermalStatus < 0) {
            tvThermal.setTextColor(getColor(R.color.muted));
        } else if (s.thermalStatus == 0) {
            tvThermal.setTextColor(getColor(R.color.good));
        } else if (s.thermalStatus == 1) {
            tvThermal.setTextColor(getColor(R.color.warn));
        } else if (s.thermalStatus == 2) {
            tvThermal.setTextColor(getColor(R.color.accent_light));
        } else {
            tvThermal.setTextColor(getColor(R.color.bad));
        }

        tvElapsed.setText(formatElapsed(s.elapsedMs));
        tvModules.setText(s.starting ? "正在检查温度和负载…" : s.stopping ? "正在释放资源…"
                : buildModuleSummary(cfg, s, active));
        updateRootStatus(s, running, cfg);

        heatOverlay.setVisibility(showOverlay ? View.VISIBLE : View.GONE);
        if (showOverlay) {
            tvOverlayTemp.setText(formatTemp(s.batteryTemp) + "°C");
            StringBuilder overlayStatus = new StringBuilder();
            overlayStatus.append("电池温度  ·  已运行 ").append(formatElapsed(s.elapsedMs));
            overlayStatus.append("\nCPU ").append(s.cpuTemp > 0f
                    ? String.format(Locale.US, "%.1f°C", s.cpuTemp) : "--");
            overlayStatus.append("  ·  ").append(HeatConfig.modeName(cfg.mode)).append("模式");
            if (cfg.network) {
                overlayStatus.append("  ·  网络 ").append(formatBytes(s.networkBytes));
            }
            tvOverlayStatus.setText(overlayStatus.toString());
        }

        btnStart.setEnabled(!s.stopping);
        if (running) {
            btnStart.setText(s.stopping ? "正在停止…" : s.starting ? "取消启动" : "停止升温");
            btnStart.setBackgroundResource(R.drawable.bg_btn_stop);
            btnStart.setTextColor(0xFFFFA28F);
        } else {
            btnStart.setText("开始升温");
            btnStart.setBackgroundResource(R.drawable.bg_btn_start);
            btnStart.setTextColor(0xFFFFFFFF);
        }

        if (active && cfg.tempLimit > 0f && !Float.isFinite(s.batteryTemp)) {
            tvBanner.setText("电池温度暂不可用，连续 3 次读取失败将自动停止");
            tvBanner.setVisibility(View.VISIBLE);
        } else if (running) {
            tvBanner.setVisibility(View.GONE);
        } else if (HeatState.lastStopReason != null && HeatState.lastStopReason.length() > 0
                && !"已手动停止".equals(HeatState.lastStopReason)) {
            tvBanner.setText("已停止：" + HeatState.lastStopReason);
            tvBanner.setVisibility(View.VISIBLE);
        } else {
            tvBanner.setVisibility(View.GONE);
        }

        applyWindowForState(active, cfg);
    }

    private void updateRootStatus(HeatState.Snapshot s, boolean running, HeatConfig cfg) {
        if (tvRootStatus == null) return;
        if (running && cfg.rootBoost) {
            if (s.rootActive) {
                tvRootStatus.setText(s.rootMessage != null && s.rootMessage.length() > 0
                        ? "Root 生效 · " + shortText(s.rootMessage, 42) : "Root 生效");
                tvRootStatus.setTextColor(getColor(R.color.good));
            } else if (s.rootError != null && s.rootError.length() > 0) {
                tvRootStatus.setText("Root 不可用 · " + shortText(s.rootError, 42));
                tvRootStatus.setTextColor(getColor(R.color.bad));
            } else {
                tvRootStatus.setText("Root 授权 / 应用中…");
                tvRootStatus.setTextColor(getColor(R.color.warn));
            }
            return;
        }
        if (RootStateManager.needsRecovery(this)) {
            String err = RootStateManager.getLastError(this);
            tvRootStatus.setText(err != null && err.length() > 0
                    ? "Root 恢复待处理 · " + shortText(err, 42)
                    : "Root 恢复待处理（下次启动自动恢复）");
            tvRootStatus.setTextColor(getColor(R.color.warn));
        } else {
            String err = RootStateManager.getLastError(this);
            if (err != null && err.length() > 0) {
                tvRootStatus.setText("上次 Root 操作失败 · " + shortText(err, 42));
                tvRootStatus.setTextColor(getColor(R.color.bad));
            } else if (cfg.rootBoost) {
                tvRootStatus.setText("启动加热时请求 Root 授权");
                tvRootStatus.setTextColor(getColor(R.color.muted2));
            } else {
                tvRootStatus.setText("未启用（保留系统温控）");
                tvRootStatus.setTextColor(getColor(R.color.muted2));
            }
        }
    }

    private static String shortText(String text, int max) {
        if (text == null) return "";
        String s = text.replace('\n', ' ').trim();
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }

    private String buildModuleSummary(HeatConfig cfg, HeatState.Snapshot s, boolean running) {
        int cores = Runtime.getRuntime().availableProcessors();
        LoadSettings settings = LoadSettings.from(cfg, cores);
        int threads = (running && s.cpuThreads > 0) ? s.cpuThreads : settings.cpuThreads;
        int duty = (running && s.cpuDutyPercent > 0) ? s.cpuDutyPercent : settings.cpuDutyPercent;
        StringBuilder sb = new StringBuilder();
        if (cfg.cpuEnabled) {
            sb.append("CPU ×").append(threads).append(" · ").append(duty).append("%");
        } else {
            sb.append("CPU 关闭");
        }
        if (!cfg.gpuEnabled || settings.gpuSize <= 0) {
            sb.append("  ·  GPU 关闭");
        } else if (running && s.gpuRequested && !s.gpuActive) {
            if (s.gpuError != null && s.gpuError.length() > 0) {
                sb.append("  ·  GPU 不可用");
            } else {
                sb.append("  ·  GPU 启动中");
            }
        } else {
            sb.append("  ·  GPU ").append(cfg.mode == HeatConfig.MODE_EXTREME ? "满载" : "中载");
        }
        if (cfg.network) {
            sb.append("  ·  网络");
            if (running && s.networkBytes > 0L) {
                sb.append(" ").append(formatBytes(s.networkBytes));
                if (s.networkMaxBytes == NetworkBurner.UNLIMITED_BYTES || s.networkMaxBytes <= 0L) {
                    sb.append("（无上限）");
                } else {
                    sb.append("/").append(formatBytes(s.networkMaxBytes));
                }
                if (s.networkSpeedBps > 0L) sb.append(" ").append(formatBytes(s.networkSpeedBps)).append("/s");
            }
        }
        if (cfg.vibrate) {
            sb.append("  ·  振动");
        }
        if (cfg.maxBrightness) {
            sb.append("  ·  强光屏幕");
        }
        if (cfg.speaker) {
            if (running && s.speakerRequested && !s.speakerActive) {
                sb.append("  ·  扬声器不可用");
            } else {
                sb.append("  ·  扬声器");
            }
        }
        if (cfg.torch) {
            if (running && s.torchRequested && !s.torchActive) {
                sb.append("  ·  闪光灯不可用");
            } else {
                sb.append("  ·  闪光灯");
            }
        }
        if (cfg.rootBoost) {
            if (running) {
                if (s.rootActive) {
                    if (s.rootMessage != null && s.rootMessage.contains("无需修改")) {
                        sb.append("  ·  Root 已授权");
                    } else {
                        sb.append("  ·  Root 生效");
                    }
                } else if (s.rootError != null && s.rootError.length() > 0) {
                    sb.append("  ·  Root 不可用");
                } else {
                    sb.append("  ·  Root 授权中");
                }
            } else {
                sb.append("  ·  Root 性能模式");
            }
        }
        return sb.toString();
    }

    private void applyWindowForState(boolean running, HeatConfig cfg) {
        Window window = getWindow();
        WindowManager.LayoutParams lp = window.getAttributes();
        float target = (running && cfg != null && cfg.maxBrightness)
                ? 1.0f
                : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        if (Math.abs(lp.screenBrightness - target) > 0.001f) {
            lp.screenBrightness = target;
            window.setAttributes(lp);
        }
        int flags = window.getAttributes().flags;
        boolean keepOn = (flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0;
        if (running && !keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else if (!running && keepOn) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    public void onHeatState(final HeatState.Snapshot snapshot) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            handleState(snapshot);
        } else {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    handleState(snapshot);
                }
            });
        }
    }

    private void handleState(HeatState.Snapshot s) {
        if (!listenerRegistered || s != HeatState.current) return;
        boolean running = s.running;
        if (running) {
            if (!lastRunning) {
                gauge.removeCallbacks(previewTick);
                history.clear();
                spark.setSamples(history);
                overlayDismissed = false;
            }
            if (!s.starting && !s.stopping && s.batteryTemp > 0f) {
                history.add(s.batteryTemp);
                while (history.size() > MAX_HISTORY) {
                    history.remove(0);
                }
                spark.setSamples(history);
            }
        } else if (lastRunning && HeatState.lastStopReason != null
                && HeatState.lastStopReason.length() > 0
                && !"已手动停止".equals(HeatState.lastStopReason)) {
            Toast.makeText(this, "已停止：" + HeatState.lastStopReason, Toast.LENGTH_SHORT).show();
        }
        if (!running && lastRunning) previewTick.run();
        lastRunning = running;
        updateUi(s);
    }

    @Override
    public void onBackPressed() {
        if (heatOverlay != null && heatOverlay.getVisibility() == View.VISIBLE) {
            overlayDismissed = true;
            updateUi(HeatState.current);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!listenerRegistered) {
            HeatState.addListener(this);
            listenerRegistered = true;
        }
        syncFromState();
    }

    @Override
    protected void onStop() {
        gauge.removeCallbacks(previewTick);
        if (listenerRegistered) {
            HeatState.removeListener(this);
            listenerRegistered = false;
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (listenerRegistered) {
            HeatState.removeListener(this);
            listenerRegistered = false;
        }
        if (previewExecutor != null) previewExecutor.shutdownNow();
        super.onDestroy();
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

    private static String formatTemp(float temp) {
        if (Float.isNaN(temp) || temp <= 0f) return "--";
        return String.format(Locale.US, "%.1f", temp);
    }
}
