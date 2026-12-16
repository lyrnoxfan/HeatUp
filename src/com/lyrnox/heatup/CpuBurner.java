package com.lyrnox.heatup;

import java.util.concurrent.atomic.AtomicLong;

public final class CpuBurner implements LoadModule {
    private static final long WORK_BURST_NS = 8_000_000L;

    private final AtomicLong generation = new AtomicLong(0L);
    private final AtomicLong workUnits = new AtomicLong(0L);
    private volatile boolean requested;
    private volatile boolean running;
    private volatile boolean active;
    private volatile int threadCount = 1;
    private volatile int dutyPercent = 100;
    private volatile String error = "";
    private volatile double sinkGuard;
    private Thread[] threads;

    public void configure(LoadSettings settings) {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        threadCount = Math.max(1, Math.min(settings.cpuThreads, cores * 2));
        dutyPercent = Math.max(5, Math.min(100, settings.cpuDutyPercent));
    }

    @Override
    public synchronized void start() {
        stop();
        requested = true;
        error = "";
        active = false;
        running = true;
        workUnits.set(0L);
        final long gen = generation.incrementAndGet();
        final int n = Math.max(1, threadCount);
        final int duty = Math.max(5, Math.min(100, dutyPercent));
        Thread[] created = new Thread[n];
        try {
            for (int i = 0; i < n; i++) {
                final int id = i;
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        burn(gen, id, duty);
                    }
                }, "HeatCpu-" + i);
                thread.setDaemon(true);
                thread.setPriority(Thread.MAX_PRIORITY);
                created[i] = thread;
            }
            threads = created;
            int started = 0;
            for (Thread thread : created) {
                thread.start();
                started++;
            }
            active = started == n;
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            running = false;
            active = false;
            generation.incrementAndGet();
            for (Thread thread : created) {
                if (thread != null) {
                    try {
                        thread.interrupt();
                    } catch (Throwable ignored) {
                    }
                }
            }
            threads = null;
        }
    }

    private void burn(long gen, int id, int duty) {
        double x = 0.123456 + id * 0.017;
        double y = 0.654321 + id * 0.013;
        double acc = 0.0;
        long localUnits = 0L;
        long idleNs = 0L;
        if (duty < 100) {
            idleNs = WORK_BURST_NS * (100L - duty) / duty;
            idleNs = Math.max(0L, Math.min(idleNs, 500_000_000L));
        }
        try {
            while (running && generation.get() == gen) {
                long workEnd = System.nanoTime() + WORK_BURST_NS;
                do {
                    for (int i = 0; i < 2048; i++) {
                        x = Math.sin(x * 1.000001 + y * 0.000001)
                                + Math.cos(y * 0.999999 + x * 0.000002);
                        y = Math.sqrt(Math.abs(x) + 1.0) * 1.000001
                                + (x * y) * 0.0000001;
                        acc += x * y - Math.sin(acc * 0.0001);
                        x += 0.000001;
                        localUnits++;
                    }
                } while (running && generation.get() == gen && System.nanoTime() < workEnd);
                if (localUnits >= 65536L) {
                    workUnits.addAndGet(localUnits);
                    localUnits = 0L;
                }
                if (!running || generation.get() != gen) break;
                if (idleNs > 0L) {
                    long ms = idleNs / 1_000_000L;
                    int ns = (int) (idleNs % 1_000_000L);
                    try {
                        Thread.sleep(ms, ns);
                    } catch (InterruptedException e) {
                        if (!running || generation.get() != gen) break;
                    }
                }
            }
        } finally {
            sinkGuard = acc + x + y;
            if (localUnits > 0L) workUnits.addAndGet(localUnits);
        }
    }

    @Override
    public synchronized void stop() {
        requested = false;
        running = false;
        active = false;
        generation.incrementAndGet();
        error = "";
        Thread[] current = threads;
        threads = null;
        if (current == null) return;
        for (Thread thread : current) {
            if (thread != null) thread.interrupt();
        }
        long deadline = System.currentTimeMillis() + 700L;
        for (Thread thread : current) {
            if (thread == null) continue;
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0L) break;
            try {
                thread.join(remaining);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    @Override
    public boolean isRequested() {
        return requested;
    }

    @Override
    public boolean isRunning() {
        return running && active;
    }

    @Override
    public String getName() {
        return "CPU";
    }

    @Override
    public String getState() {
        if (requested && running && active) return STATE_RUNNING;
        if (requested && error != null && error.length() > 0) return STATE_ERROR;
        if (requested) return STATE_STARTING;
        return STATE_STOPPED;
    }

    @Override
    public String getError() {
        return error == null ? "" : error;
    }

    @Override
    public String getSummary() {
        if (error != null && error.length() > 0) return "错误: " + error;
        if (!requested) return "停止";
        return "CPU ×" + threadCount + " · " + dutyPercent + "%";
    }

    public int getThreadCount() {
        return threadCount;
    }

    public int getDutyPercent() {
        return dutyPercent;
    }

    public long getWorkUnits() {
        return workUnits.get();
    }
}
