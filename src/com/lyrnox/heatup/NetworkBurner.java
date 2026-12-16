package com.lyrnox.heatup;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public final class NetworkBurner {
    public static final long MAX_BYTES = 1024L * 1024L * 1024L;

    private static final String[] URLS = new String[]{
            "https://speed.cloudflare.com/__down?bytes=25000000",
            "https://proof.ovh.net/files/100Mb.dat",
            "https://ash-speed.hetzner.com/100MB.bin",
            "https://mirror.leaseweb.com/speedtest/100mb.bin"
    };

    private volatile boolean running;
    private final AtomicLong bytes = new AtomicLong(0L);
    private Thread[] threads;
    private final List<HttpURLConnection> active = new ArrayList<HttpURLConnection>();

    public void start(int threadCount) {
        stop();
        running = true;
        bytes.set(0L);
        int n = Math.max(1, threadCount);
        threads = new Thread[n];
        for (int i = 0; i < n; i++) {
            final int id = i;
            Thread thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    loop(id);
                }
            }, "HeatNet-" + i);
            thread.setDaemon(true);
            threads[i] = thread;
            thread.start();
        }
    }

    private void loop(int id) {
        byte[] buffer = new byte[64 * 1024];
        int index = id % URLS.length;
        while (running && bytes.get() < MAX_BYTES) {
            HttpURLConnection connection = null;
            InputStream input = null;
            try {
                URL url = new URL(URLS[index % URLS.length]);
                index++;
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(6000);
                connection.setReadTimeout(8000);
                connection.setInstanceFollowRedirects(true);
                connection.setUseCaches(false);
                connection.setRequestProperty("User-Agent", "HeatUp/1.0");
                connection.setRequestProperty("Accept-Encoding", "identity");
                connection.setRequestProperty("Cache-Control", "no-cache");
                synchronized (active) {
                    active.add(connection);
                }
                connection.connect();
                int code = connection.getResponseCode();
                if (code >= 200 && code < 300) {
                    input = connection.getInputStream();
                    int read;
                    while (running && bytes.get() < MAX_BYTES && (read = input.read(buffer)) > 0) {
                        bytes.addAndGet(read);
                    }
                } else {
                    sleep(400L);
                }
            } catch (Throwable ignored) {
                sleep(500L);
            } finally {
                if (input != null) {
                    try {
                        input.close();
                    } catch (Throwable ignored) {
                    }
                }
                if (connection != null) {
                    synchronized (active) {
                        active.remove(connection);
                    }
                    try {
                        connection.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public void stop() {
        running = false;
        List<HttpURLConnection> copy;
        synchronized (active) {
            copy = new ArrayList<HttpURLConnection>(active);
            active.clear();
        }
        for (HttpURLConnection connection : copy) {
            try {
                connection.disconnect();
            } catch (Throwable ignored) {
            }
        }
        Thread[] current = threads;
        threads = null;
        if (current == null) return;
        for (Thread thread : current) {
            if (thread != null) thread.interrupt();
        }
        long deadline = System.currentTimeMillis() + 320L;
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

    public long getBytes() {
        return bytes.get();
    }
}
