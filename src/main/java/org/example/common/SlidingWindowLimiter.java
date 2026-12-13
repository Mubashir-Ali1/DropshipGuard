package org.example.common;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "At most N events per key in the last window" — used per IP address for product lookups and wrong admin keys.
 * In memory (one backend instance); old keys are swept so the map can't grow without bound.
 */
public class SlidingWindowLimiter {

    private final int limit;
    private final long windowMillis;
    private final Map<String, Deque<Long>> events = new ConcurrentHashMap<>();
    private volatile long lastSweep = System.currentTimeMillis();

    public SlidingWindowLimiter(int limit, long windowMillis) {
        this.limit = Math.max(1, limit);
        this.windowMillis = windowMillis;
    }

    /** Records an event; false when the key is already over the limit (the event is then not counted). */
    public boolean tryAcquire(String key) {
        long now = System.currentTimeMillis();
        sweep(now);
        Deque<Long> q = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            trim(q, now);
            if (q.size() >= limit) {
                return false;
            }
            q.addLast(now);
            return true;
        }
    }

    /** True when the key has reached the limit, without recording anything. */
    public boolean isBlocked(String key) {
        Deque<Long> q = events.get(key);
        if (q == null) {
            return false;
        }
        synchronized (q) {
            trim(q, System.currentTimeMillis());
            return q.size() >= limit;
        }
    }

    public void record(String key) {
        long now = System.currentTimeMillis();
        Deque<Long> q = events.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            trim(q, now);
            q.addLast(now);
        }
    }

    /** Events of this key in the current window. */
    public int count(String key) {
        Deque<Long> q = events.get(key);
        if (q == null) {
            return 0;
        }
        synchronized (q) {
            trim(q, System.currentTimeMillis());
            return q.size();
        }
    }

    public void reset(String key) {
        events.remove(key);
    }

    private void trim(Deque<Long> q, long now) {
        while (!q.isEmpty() && q.peekFirst() <= now - windowMillis) {
            q.pollFirst();
        }
    }

    private void sweep(long now) {
        if (now - lastSweep < windowMillis) {
            return;
        }
        lastSweep = now;
        events.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                trim(e.getValue(), now);
                return e.getValue().isEmpty();
            }
        });
    }
}
