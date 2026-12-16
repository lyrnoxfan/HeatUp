package com.lyrnox.heatup;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe global byte budget. A thread reserves at most the remaining
 * budget before reading, then commits the actual read and returns unused bytes.
 * Total committed bytes can never exceed the configured limit.
 */
public final class TrafficBudget {
    /** Sentinel used for an unlimited network session. */
    public static final long UNLIMITED = Long.MAX_VALUE;

    private final long limit;
    private final AtomicLong reserved = new AtomicLong(0L);
    private final AtomicLong committed = new AtomicLong(0L);

    public TrafficBudget(long limitBytes) {
        this.limit = Math.max(0L, limitBytes);
    }

    public long getLimit() {
        return limit;
    }

    public boolean isUnlimited() {
        return limit == UNLIMITED;
    }

    public long getCommitted() {
        return committed.get();
    }

    public long getReserved() {
        return reserved.get();
    }

    /**
     * Reserves up to maxWant bytes without exceeding the global limit.
     * Returns 0 when no budget remains.
     */
    public int reserve(int maxWant) {
        if (maxWant <= 0) return 0;
        if (isUnlimited()) return maxWant;
        while (true) {
            long r = reserved.get();
            long remaining = limit - r;
            if (remaining <= 0L) return 0;
            int want = (int) Math.min((long) maxWant, remaining);
            if (reserved.compareAndSet(r, r + want)) {
                return want;
            }
        }
    }

    /**
     * Commits actual bytes read and returns the unused part of the reservation.
     */
    public void commit(int actualRead, int reservedUnused) {
        if (actualRead > 0) committed.addAndGet(actualRead);
        if (isUnlimited()) return;
        if (reservedUnused > 0) reserved.addAndGet(-reservedUnused);
    }

    public void releaseReservation(int bytes) {
        if (isUnlimited()) return;
        if (bytes > 0) reserved.addAndGet(-bytes);
    }

    public boolean isExhausted() {
        if (isUnlimited()) return false;
        return committed.get() >= limit || reserved.get() >= limit;
    }
}
