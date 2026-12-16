package com.lyrnox.heatup;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

public final class NetworkBurner implements LoadModule {
    /** Unlimited network mode; kept as MAX_BYTES alias for compatibility. */
    public static final long UNLIMITED_BYTES = TrafficBudget.UNLIMITED;
    public static final long MAX_BYTES = UNLIMITED_BYTES;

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

    private final AtomicLong generation = new AtomicLong(0L);
    private volatile boolean requested;
    private volatile boolean running;
    private volatile boolean active;
    private volatile boolean limitReached;
    private volatile int threadCount = 2;
    private volatile long maxBytes = UNLIMITED_BYTES;
    private volatile long rateLimitBps = 0L;
    private volatile String error = "";
    private volatile long startedAtNs;
    private volatile long finishedAtNs;
    private volatile TrafficBudget budget;
    private Thread[] threads;
    private String[] urls = DEFAULT_URLS;
    private final List<ConnectionHandle> activeHandles = new ArrayList<ConnectionHandle>();
    private final Object rateLock = new Object();
    private long nextAllowedNs;

    public void configure(LoadSettings settings) {
        threadCount = Math.max(1, Math.min(8, settings.networkThreads));
        maxBytes = settings.networkMaxBytes > 0L ? settings.networkMaxBytes : UNLIMITED_BYTES;
        rateLimitBps = Math.max(0L, settings.networkRateLimitBps);
    }

    public void setUrls(String[] urls) {
        if (urls != null && urls.length > 0) {
            this.urls = urls.clone();
        }
    }

    @Override
    public synchronized void start() {
        stop();
        requested = true;
        running = true;
        active = false;
        limitReached = false;
        error = "";
        startedAtNs = System.nanoTime();
        finishedAtNs = 0L;
        final TrafficBudget myBudget = new TrafficBudget(maxBytes);
        budget = myBudget;
        synchronized (rateLock) {
            nextAllowedNs = startedAtNs;
        }
        final long gen = generation.incrementAndGet();
        final int n = Math.max(1, threadCount);
        Thread[] created = new Thread[n];
        try {
            for (int i = 0; i < n; i++) {
                final int id = i;
                Thread thread = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        loop(gen, id, myBudget);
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

    private boolean isGenRunning(long gen) {
        return running && generation.get() == gen;
    }

    private void loop(long gen, int id, TrafficBudget myBudget) {
        byte[] buffer = new byte[64 * 1024];
        String[] currentUrls = urls;
        int index = Math.abs(id) % currentUrls.length;
        while (isGenRunning(gen)) {
            if (myBudget.getCommitted() >= myBudget.getLimit()) {
                markLimitReached(gen, myBudget);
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
                connection.setRequestProperty("User-Agent", "HeatUp/2.1");
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("Cache-Control", "no-cache");
                handle = new ConnectionHandle();
                handle.connection = connection;
                synchronized (activeHandles) {
                    activeHandles.add(handle);
                }
                connection.connect();
                if (!isGenRunning(gen)) break;
                int code = connection.getResponseCode();
                if (!isGenRunning(gen)) break;
                if (code < 200 || code >= 300) {
                    error = "HTTP " + code;
                    sleepInterruptible(gen, 400L);
                    continue;
                }
                InputStream input = connection.getInputStream();
                handle.input = input;
                error = "";
                while (isGenRunning(gen)) {
                    int want = myBudget.reserve(buffer.length);
                    if (want <= 0) {
                        if (myBudget.getCommitted() >= myBudget.getLimit()) {
                            markLimitReached(gen, myBudget);
                            break;
                        }
                        // Remaining budget is reserved by other threads; wait for
                        // them to commit/release instead of stopping early.
                        sleepInterruptible(gen, 10L);
                        continue;
                    }
                    int read;
                    try {
                        read = input.read(buffer, 0, want);
                    } catch (Throwable readError) {
                        myBudget.releaseReservation(want);
                        throw readError;
                    }
                    if (read <= 0) {
                        myBudget.releaseReservation(want);
                        break;
                    }
                    myBudget.commit(read, want - read);
                    if (!active) active = true;
                    throttle(gen, read);
                }
            } catch (Throwable t) {
                if (isGenRunning(gen)) {
                    String msg = t.getMessage();
                    error = t.getClass().getSimpleName()
                            + (msg == null || msg.length() == 0 ? "" : ": " + msg);
                    sleepInterruptible(gen, 500L);
                }
            } finally {
                closeHandle(handle);
            }
        }
        if (isGenRunning(gen) && myBudget.getCommitted() >= myBudget.getLimit()) {
            markLimitReached(gen, myBudget);
        }
    }

    private void markLimitReached(long gen, TrafficBudget myBudget) {
        if (generation.get() != gen) return;
        if (myBudget == null || myBudget.getCommitted() < myBudget.getLimit()) {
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
        synchronized (activeHandles) {
            activeHandles.remove(handle);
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

    private void throttle(long gen, int readBytes) {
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
        while (isGenRunning(gen) && sleepNs > 0L) {
            long chunk = Math.min(sleepNs, 100_000_000L);
            long ms = chunk / 1_000_000L;
            int ns = (int) (chunk % 1_000_000L);
            try {
                Thread.sleep(ms, ns);
            } catch (InterruptedException e) {
                if (!isGenRunning(gen)) return;
            }
            sleepNs -= chunk;
        }
    }

    private void sleepInterruptible(long gen, long ms) {
        long remaining = ms;
        while (isGenRunning(gen) && remaining > 0L) {
            long chunk = Math.min(remaining, 100L);
            try {
                Thread.sleep(chunk);
            } catch (InterruptedException e) {
                if (!isGenRunning(gen)) return;
            }
            remaining -= chunk;
        }
    }

    @Override
    public synchronized void stop() {
        requested = false;
        running = false;
        active = false;
        generation.incrementAndGet();
        error = "";
        if (startedAtNs > 0L && finishedAtNs <= 0L) {
            finishedAtNs = System.nanoTime();
        }
        List<ConnectionHandle> copy;
        synchronized (activeHandles) {
            copy = new ArrayList<ConnectionHandle>(activeHandles);
            activeHandles.clear();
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
        return running && active;
    }

    @Override
    public String getName() {
        return "网络";
    }

    @Override
    public String getState() {
        if (requested && limitReached) return STATE_LIMIT;
        if (requested && running && active) return STATE_RUNNING;
        if (requested && running) return STATE_STARTING;
        if (requested && error != null && error.length() > 0) return STATE_ERROR;
        return STATE_STOPPED;
    }

    @Override
    public String getError() {
        return error == null ? "" : error;
    }

    @Override
    public String getSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(formatBytes(getBytes()));
        if (isUnlimited()) {
            sb.append(" / 无上限");
        } else {
            sb.append(" / ").append(formatBytes(getMaxBytes()));
        }
        long speed = getSpeedBytesPerSec();
        if (speed > 0L) {
            sb.append(" · ").append(formatBytes(speed)).append("/s");
        }
        if (limitReached) sb.append(" · 已达上限");
        if (error != null && error.length() > 0) sb.append(" · ").append(error);
        if (requested && !active && !limitReached && (error == null || error.length() == 0)) {
            sb.append(" · 连接中");
        }
        return sb.toString();
    }

    public long getBytes() {
        TrafficBudget b = budget;
        return b == null ? 0L : b.getCommitted();
    }

    public long getMaxBytes() {
        TrafficBudget b = budget;
        return b == null ? maxBytes : b.getLimit();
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

    public boolean isUnlimited() {
        return getMaxBytes() == UNLIMITED_BYTES;
    }

    private static String formatBytes(long value) {
        if (value < 1024L) return value + " B";
        if (value < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", value / 1024.0);
        return String.format(Locale.US, "%.1f MB", value / 1048576.0);
    }
}
