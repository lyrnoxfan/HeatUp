package com.lyrnox.heatup;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class NetworkBurner implements LoadModule {
    public static final long MAX_BYTES = 1024L * 1024L * 1024L;

    public static final String[] DEFAULT_URLS = new String[]{
            "https://speed.cloudflare.com/__down?bytes=25000000",
            "https://proof.ovh.net/files/100Mb.dat",
            "https://ash-speed.hetzner.com/100MB.bin",
            "https://mirror.leaseweb.com/speedtest/100mb.bin"
    };

    private static final class ConnectionHandle {
        HttpURLConnection connection;
        volatile InputStream input;
    }

    private volatile boolean requested;
    private volatile boolean running;
    private volatile boolean limitReached;
    private volatile int threadCount = 2;
    private volatile long maxBytes = MAX_BYTES;
    private volatile long rateLimitBps = 0L;
    private volatile String error = "";
    private volatile long startedAtNs;
    private volatile long finishedAtNs;
    private TrafficBudget budget;
    private Thread[] threads;
    private String[] urls = DEFAULT_URLS;
    private final List<ConnectionHandle> active = new ArrayList<ConnectionHandle>();
    private final Object rateLock = new Object();
    private long nextAllowedNs;

    public void configure(LoadSettings settings) {
        threadCount = Math.max(1, Math.min(8, settings.networkThreads));
        maxBytes = settings.networkMaxBytes > 0L ? settings.networkMaxBytes : MAX_BYTES;
        rateLimitBps = Math.max(0L, settings.networkRateLimitBps);
    }

    public void setUrls(String[] urls) {
        if (urls != null && urls.length > 0) {
            this.urls = urls.clone();
        }
    }

    @Override
    public void start() {
        stop();
        requested = true;
        running = true;
        limitReached = false;
        error = "";
        startedAtNs = System.nanoTime();
        finishedAtNs = 0L;
        budget = new TrafficBudget(maxBytes);
        synchronized (rateLock) {
            nextAllowedNs = startedAtNs;
        }
        final int n = Math.max(1, threadCount);
        Thread[] created = new Thread[n];
        try {
            for (int i = 0; i < n; i++) {
                final int id = i;
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        loop(id);
                    }
                }, "HeatNet-" + i);
                thread.setDaemon(true);
                created[i] = thread;
            }
            threads = created;
            for (Thread thread : created) {
                thread.start();
            }
        } catch (Throwable t) {
            error = t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
            running = false;
            threads = null;
        }
    }

    private void loop(int id) {
        byte[] buffer = new byte[64 * 1024];
        String[] currentUrls = urls;
        int index = Math.abs(id) % currentUrls.length;
        while (running) {
            if (budget.getCommitted() >= budget.getLimit()) {
                markLimitReached();
                break;
            }
            ConnectionHandle handle = null;
            try {
                URL url = new URL(currentUrls[index % currentUrls.length]);
                index++;
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(6000);
                connection.setReadTimeout(8000);
                connection.setInstanceFollowRedirects(true);
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent", "HeatUp/1.1");
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("Cache-Control", "no-cache");
                handle = new ConnectionHandle();
                handle.connection = connection;
                synchronized (active) {
                    active.add(handle);
                }
                connection.connect();
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) {
                    error = "HTTP " + code;
                    sleepInterruptible(400L);
                    continue;
                }
                InputStream input = connection.getInputStream();
                handle.input = input;
                error = "";
                while (running) {
                    int want = budget.reserve(buffer.length);
                    if (want <= 0) {
                        if (budget.getCommitted() >= budget.getLimit()) {
                            markLimitReached();
                            break;
                        }
                        // Remaining budget is reserved by other threads; wait for
                        // them to commit/release instead of stopping early.
                        sleepInterruptible(10L);
                        continue;
                    }
                    int read;
                    try {
                        read = input.read(buffer, 0, want);
                    } catch (Throwable readError) {
                        budget.releaseReservation(want);
                        throw readError;
                    }
                    if (read <= 0) {
                        budget.releaseReservation(want);
                        break;
                    }
                    budget.commit(read, want - read);
                    throttle(read);
                }
            } catch (Throwable t) {
                if (running) {
                    String msg = t.getMessage();
                    error = t.getClass().getSimpleName()
                            + (msg == null || msg.length() == 0 ? "" : ": " + msg);
                    sleepInterruptible(500L);
                }
            } finally {
                closeHandle(handle);
            }
        }
        if (budget != null && budget.getCommitted() >= budget.getLimit()) {
            markLimitReached();
        }
    }

    private void markLimitReached() {
        if (budget == null || budget.getCommitted() < budget.getLimit()) {
            return;
        }
        if (!limitReached) {
            limitReached = true;
            finishedAtNs = System.nanoTime();
        }
        running = false;
    }

    private void closeHandle(ConnectionHandle handle) {
        if (handle == null) return;
        synchronized (active) {
            active.remove(handle);
        }
        InputStream input = handle.input;
        if (input != null) {
            try {
                input.close();
            } catch (Throwable ignored) {
            }
        }
        if (handle.connection != null) {
            try {
                handle.connection.disconnect();
            } catch (Throwable ignored) {
            }
        }
    }

    private void throttle(int readBytes) {
        long limit = rateLimitBps;
        if (limit <= 0L || readBytes <= 0) return;
        long now = System.nanoTime();
        long needNs = (long) ((double) readBytes / (double) limit * 1_000_000_000.0);
        long sleepNs;
        synchronized (rateLock) {
            long start = Math.max(now, nextAllowedNs);
            nextAllowedNs = start + needNs;
            sleepNs = nextAllowedNs - now;
        }
        while (running && sleepNs > 0L) {
            long chunk = Math.min(sleepNs, 100_000_000L);
            long ms = chunk / 1_000_000L;
            int ns = (int) (chunk % 1_000_000L);
            try {
                Thread.sleep(ms, ns);
            } catch (InterruptedException e) {
                if (!running) return;
            }
            sleepNs -= chunk;
        }
    }

    private void sleepInterruptible(long ms) {
        long remaining = ms;
        while (running && remaining > 0L) {
            long chunk = Math.min(remaining, 100L);
            try {
                Thread.sleep(chunk);
            } catch (InterruptedException e) {
                if (!running) return;
            }
            remaining -= chunk;
        }
    }

    @Override
    public void stop() {
        running = false;
        requested = false;
        if (startedAtNs > 0L && finishedAtNs <= 0L) {
            finishedAtNs = System.nanoTime();
        }
        List<ConnectionHandle> copy;
        synchronized (active) {
            copy = new ArrayList<ConnectionHandle>(active);
            active.clear();
        }
        for (ConnectionHandle handle : copy) {
            InputStream input = handle.input;
            if (input != null) {
                try {
                    input.close();
                } catch (Throwable ignored) {
                }
            }
            if (handle.connection != null) {
                try {
                    handle.connection.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
        Thread[] current = threads;
        threads = null;
        if (current == null) return;
        for (Thread thread : current) {
            if (thread != null) thread.interrupt();
        }
        long deadline = System.currentTimeMillis() + 1200L;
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
        return running;
    }

    @Override
    public String getName() {
        return "网络";
    }

    @Override
    public String getState() {
        if (running) return STATE_RUNNING;
        if (limitReached) return STATE_LIMIT;
        if (error != null && error.length() > 0) return STATE_ERROR;
        return STATE_STOPPED;
    }

    @Override
    public String getError() {
        return error == null ? "" : error;
    }

    @Override
    public String getSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(formatBytes(getBytes())).append(" / ").append(formatBytes(getMaxBytes()));
        long speed = getSpeedBytesPerSec();
        if (speed > 0L) {
            sb.append(" · ").append(formatBytes(speed)).append("/s");
        }
        if (limitReached) sb.append(" · 已达上限");
        return sb.toString();
    }

    public long getBytes() {
        return budget == null ? 0L : budget.getCommitted();
    }

    public long getMaxBytes() {
        return budget == null ? maxBytes : budget.getLimit();
    }

    public long getSpeedBytesPerSec() {
        long start = startedAtNs;
        if (start <= 0L) return 0L;
        long end = finishedAtNs > 0L ? finishedAtNs : System.nanoTime();
        long elapsedNs = end - start;
        if (elapsedNs <= 0L) return 0L;
        return (long) (getBytes() / (elapsedNs / 1_000_000_000.0));
    }

    public boolean isLimitReached() {
        return limitReached;
    }

    private static String formatBytes(long value) {
        if (value < 1024L) return value + " B";
        if (value < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", value / 1024.0);
        return String.format(Locale.US, "%.1f MB", value / 1048576.0);
    }
}
