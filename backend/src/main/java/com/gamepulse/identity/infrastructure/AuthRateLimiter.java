package com.gamepulse.identity.infrastructure;

import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongSupplier;

final class AuthRateLimiter {
    private static final int REQUESTS_PER_MINUTE = 10;
    private static final long WINDOW = Duration.ofMinutes(1).toNanos();

    private record Key(String ip, String route) {
    }

    private static final class Window {
        private final long started;
        private int requests;

        private Window(long started) {
            this.started = started;
        }
    }

    private final int capacity;
    private final LongSupplier nanoTime;
    private final Map<Key, Window> windows = new LinkedHashMap<>();

    AuthRateLimiter(int capacity, LongSupplier nanoTime) {
        this.capacity = capacity;
        this.nanoTime = nanoTime;
    }

    synchronized long retryAfter(String ip, String route) {
        long now = nanoTime.getAsLong();
        Iterator<Window> oldest = windows.values().iterator();
        while (oldest.hasNext()) {
            if (now - oldest.next().started < WINDOW) {
                break;
            }
            oldest.remove();
        }

        Key key = new Key(ip, route);
        Window current = windows.get(key);
        if (current == null) {
            if (windows.size() >= capacity) {
                return secondsRemaining(now, windows.values().iterator().next());
            }
            current = new Window(now);
            windows.put(key, current);
        }
        if (current.requests >= REQUESTS_PER_MINUTE) {
            return secondsRemaining(now, current);
        }
        current.requests++;
        return 0;
    }

    private static long secondsRemaining(long now, Window window) {
        return Math.ceilDiv(WINDOW - (now - window.started), 1_000_000_000L);
    }
}
