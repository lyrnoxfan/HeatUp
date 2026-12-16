package com.lyrnox.heatup;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class BenchmarkActivity extends Activity {
    private interface Task {
        void run(AtomicBoolean cancel);
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    private BenchmarkEngine engine;
    private volatile boolean running;
    private volatile AtomicBoolean cancelled = new AtomicBoolean(false);
    private int durationSec = 10;
    private long storageSizeMb = 64L;

    private TextView tvStatus;
    private TextView tvCpuResult;
    private TextView tvGpuResult;
    private TextView tvMemResult;
    private TextView tvStorageResult;
    private TextView btnBenchCancel;
    private TextView btnCpuSingle;
    private TextView btnCpuMulti;
    private TextView btnCpuSustained;
    private TextView btnGpuBench;
    private TextView btnMemBench;
    private TextView btnStorageBench;
    private TextView chipDur5;
    private TextView chipDur10;
    private TextView chipDur15;
    private TextView chipSize64;
    private TextView chipSize128;
    private SparklineView sparkCpu;
    private SparklineView sparkGpu;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(0xFF0B0807);
        window.setNavigationBarColor(0xFF0B0807);
        setContentView(R.layout.activity_benchmark);
        engine = new BenchmarkEngine(this);
        executor = Executors.newSingleThreadExecutor();
        bindViews();
        sparkCpu.setHint("持续测试后显示吞吐曲线");
        sparkGpu.setHint("GPU 测试后显示持续帧率曲线");
        setupListeners();
        updateChips();
        handleAutoRun(getIntent());
    }

    private void handleAutoRun(Intent intent) {
        if (intent == null) return;
        String auto = intent.getStringExtra("autorun");
        if (auto == null || auto.length() == 0) return;
        int dur = intent.getIntExtra("duration", 5);
        if (dur == 5 || dur == 10 || dur == 15) durationSec = dur;
        long size = intent.getLongExtra("size", 64L);
        if (size == 64L || size == 128L) storageSizeMb = size;
        updateChips();
        if ("cpu_single".equals(auto)) {
            startCpu(1, false, "CPU 单核");
        } else if ("cpu_multi".equals(auto)) {
            startCpu(Runtime.getRuntime().availableProcessors(), false, "CPU 多核");
        } else if ("cpu_sustained".equals(auto)) {
            startCpu(Runtime.getRuntime().availableProcessors(), true, "CPU 持续");
        } else if ("gpu".equals(auto)) {
            btnGpuBench.performClick();
        } else if ("mem".equals(auto)) {
            btnMemBench.performClick();
        } else if ("storage".equals(auto)) {
            btnStorageBench.performClick();
        }
    }

    private void bindViews() {
        tvStatus = (TextView) findViewById(R.id.tvBenchStatus);
        tvCpuResult = (TextView) findViewById(R.id.tvCpuResult);
        tvGpuResult = (TextView) findViewById(R.id.tvGpuResult);
        tvMemResult = (TextView) findViewById(R.id.tvMemResult);
        tvStorageResult = (TextView) findViewById(R.id.tvStorageResult);
        btnBenchCancel = (TextView) findViewById(R.id.btnBenchCancel);
        btnCpuSingle = (TextView) findViewById(R.id.btnCpuSingle);
        btnCpuMulti = (TextView) findViewById(R.id.btnCpuMulti);
        btnCpuSustained = (TextView) findViewById(R.id.btnCpuSustained);
        btnGpuBench = (TextView) findViewById(R.id.btnGpuBench);
        btnMemBench = (TextView) findViewById(R.id.btnMemBench);
        btnStorageBench = (TextView) findViewById(R.id.btnStorageBench);
        chipDur5 = (TextView) findViewById(R.id.chipBenchDur5);
        chipDur10 = (TextView) findViewById(R.id.chipBenchDur10);
        chipDur15 = (TextView) findViewById(R.id.chipBenchDur15);
        chipSize64 = (TextView) findViewById(R.id.chipBenchSize64);
        chipSize128 = (TextView) findViewById(R.id.chipBenchSize128);
        sparkCpu = (SparklineView) findViewById(R.id.sparkBenchCpu);
        sparkGpu = (SparklineView) findViewById(R.id.sparkBenchGpu);
    }

    private void setupListeners() {
        findViewById(R.id.btnBenchBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelled.set(true);
                finish();
            }
        });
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
        chipDur15.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectDuration(15);
            }
        });
        chipSize64.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectSize(64);
            }
        });
        chipSize128.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectSize(128);
            }
        });
        btnCpuSingle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startCpu(1, false, "CPU 单核");
            }
        });
        btnCpuMulti.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startCpu(Runtime.getRuntime().availableProcessors(), false, "CPU 多核");
            }
        });
        btnCpuSustained.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startCpu(Runtime.getRuntime().availableProcessors(), true, "CPU 持续");
            }
        });
        btnGpuBench.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final int seconds = durationSec;
                runBenchmark("GPU 测试", new Task() {
                    @Override
                    public void run(AtomicBoolean cancel) {
                        engine.runGpuBenchmark(seconds, listenerFor("gpu"), cancel);
                    }
                });
            }
        });
        btnMemBench.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runBenchmark("内存测试", new Task() {
                    @Override
                    public void run(AtomicBoolean cancel) {
                        engine.runMemoryBenchmark(listenerFor("mem"), cancel);
                    }
                });
            }
        });
        btnStorageBench.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final long sizeMb = storageSizeMb;
                runBenchmark("存储测试", new Task() {
                    @Override
                    public void run(AtomicBoolean cancel) {
                        engine.runStorageBenchmark(sizeMb, listenerFor("storage"), cancel);
                    }
                });
            }
        });
        btnBenchCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelled.set(true);
                tvStatus.setText("正在取消…");
            }
        });
    }

    private void startCpu(final int threads, final boolean sustained, final String label) {
        final int seconds = durationSec;
        runBenchmark(label, new Task() {
            @Override
            public void run(AtomicBoolean cancel) {
                engine.runCpuBenchmark(threads, seconds, sustained, listenerFor("cpu"), cancel);
            }
        });
    }

    private void selectDuration(int seconds) {
        if (running) return;
        durationSec = seconds;
        updateChips();
    }

    private void selectSize(long sizeMb) {
        if (running) return;
        storageSizeMb = sizeMb;
        updateChips();
    }

    private void updateChips() {
        styleChip(chipDur5, durationSec == 5);
        styleChip(chipDur10, durationSec == 10);
        styleChip(chipDur15, durationSec == 15);
        styleChip(chipSize64, storageSizeMb == 64L);
        styleChip(chipSize128, storageSizeMb == 128L);
    }

    private void styleChip(TextView chip, boolean selected) {
        chip.setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
        chip.setTextColor(getColor(selected ? R.color.accent_light : R.color.muted));
        chip.setTypeface(Typeface.create("sans-serif", selected ? Typeface.BOLD : Typeface.NORMAL));
    }

    private BenchmarkEngine.Listener listenerFor(final String target) {
        return new BenchmarkEngine.Listener() {
            @Override
            public void onProgress(final String phase, final String detail) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        tvStatus.setText(phase + " · " + detail);
                    }
                });
            }

            @Override
            public void onResult(final BenchmarkEngine.BenchmarkResult result) {
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        showResult(target, result);
                    }
                });
            }
        };
    }

    private void showResult(String target, BenchmarkEngine.BenchmarkResult result) {
        if (isFinishing() || isDestroyed()) return;
        if ("cpu".equals(target)) {
            tvCpuResult.setText(result.toText());
            setCurve(sparkCpu, result);
        } else if ("gpu".equals(target)) {
            tvGpuResult.setText(result.toText());
            setCurve(sparkGpu, result);
        } else if ("mem".equals(target)) {
            tvMemResult.setText(result.toText());
        } else if ("storage".equals(target)) {
            tvStorageResult.setText(result.toText());
        }
        String status;
        if (result.success) {
            status = result.name + " 完成";
        } else if (result.error != null && result.error.contains("取消")) {
            status = result.name + " 已取消";
        } else {
            status = result.name + " 失败：" + result.error;
        }
        tvStatus.setText(status);
        Log.i("HeatUpBench", result.toText());
    }

    private static void setCurve(SparklineView view, BenchmarkEngine.BenchmarkResult result) {
        if (result.curve != null && result.curve.size() >= 2) {
            view.setSamples(result.curve);
        } else {
            view.setSamples(new ArrayList<Float>());
        }
    }

    private void runBenchmark(final String label, final Task task) {
        if (running) return;
        running = true;
        final AtomicBoolean token = new AtomicBoolean(false);
        cancelled = token;
        tvStatus.setText(label + " 准备中…");
        btnBenchCancel.setVisibility(View.VISIBLE);
        setButtonsAlpha(0.55f);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    task.run(token);
                } catch (Throwable t) {
                    final String message = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                tvStatus.setText(label + " 异常：" + message);
                            }
                        }
                    });
                } finally {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (cancelled == token) {
                                running = false;
                                btnBenchCancel.setVisibility(View.GONE);
                                setButtonsAlpha(1.0f);
                            }
                        }
                    });
                }
            }
        });
    }

    private void setButtonsAlpha(float alpha) {
        btnCpuSingle.setAlpha(alpha);
        btnCpuMulti.setAlpha(alpha);
        btnCpuSustained.setAlpha(alpha);
        btnGpuBench.setAlpha(alpha);
        btnMemBench.setAlpha(alpha);
        btnStorageBench.setAlpha(alpha);
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }
}
