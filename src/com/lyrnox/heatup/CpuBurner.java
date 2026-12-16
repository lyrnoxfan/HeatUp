package com.lyrnox.heatup;

public final class CpuBurner {
    private volatile boolean running;
    private Thread[] threads;
    private double sink;

    public void start(int count) {
        stop();
        running = true;
        final int n = Math.max(1, count);
        threads = new Thread[n];
        for (int i = 0; i < n; i++) {
            final int id = i;
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    burn(id);
                }
            }, "HeatCpu-" + i);
            thread.setDaemon(true);
            thread.setPriority(Thread.MAX_PRIORITY);
            threads[i] = thread;
            thread.start();
        }
    }

    private void burn(int id) {
        double x = 0.123456 + id * 0.017;
        double y = 0.654321 + id * 0.013;
        double acc = 0.0;
        int round = 0;
        while (running) {
            for (int i = 0; i < 24000; i++) {
                x = Math.sin(x * 1.000001 + y * 0.000001) + Math.cos(y * 0.999999 + x * 0.000002);
                y = Math.sqrt(Math.abs(x) + 1.0) * 1.000001 + (x * y) * 0.0000001;
                acc += x * y - Math.sin(acc * 0.0001);
                x += 0.000001;
            }
            sink += acc;
            if ((round++ & 7) == 0) {
                Thread.yield();
            }
        }
        sink += x + y;
    }

    public void stop() {
        running = false;
        Thread[] current = threads;
        threads = null;
        if (current == null) return;
        for (Thread thread : current) {
            if (thread != null) thread.interrupt();
        }
        long deadline = System.currentTimeMillis() + 260L;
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

    public boolean isRunning() {
        return running;
    }
}
