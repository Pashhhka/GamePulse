package com.gamepulse.inventory.api;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.time.Clock;

final class AgentRequestLimit {
    private static final long WINDOW = 60_000L;
    private static final int CAPACITY = 10_000;
    private final int maximum;
    private final Clock clock;
    private final Map<String, Window> windows = new LinkedHashMap<>();
    private long lastTime = Long.MIN_VALUE;

    AgentRequestLimit(int maximum, Clock clock) {
        this.maximum = maximum;
        this.clock = clock;
    }

    synchronized long admit(String key) {
        long now = Math.max(lastTime, clock.millis());
        lastTime = now;
        Iterator<Window> entries = windows.values().iterator();
        while (entries.hasNext()) {
            if (now - entries.next().start < WINDOW) {
                break;
            }
            entries.remove();
        }
        Window window = windows.get(key);
        if (window == null) {
            if (windows.size() == CAPACITY) {
                return remaining(now, windows.values().iterator().next());
            }
            window = new Window(now);
            windows.put(key, window);
        }
        if (window.count >= maximum) {
            return remaining(now, window);
        }
        window.count++;
        return 0;
    }

    private static long remaining(long now, Window window) {
        return Math.ceilDiv(WINDOW - (now - window.start), 1_000L);
    }

    private static final class Window {
        private final long start;
        private int count;

        private Window(long start) {
            this.start = start;
        }
    }
}
