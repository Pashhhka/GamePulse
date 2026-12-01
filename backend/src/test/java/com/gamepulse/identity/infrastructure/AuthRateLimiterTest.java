package com.gamepulse.identity.infrastructure;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuthRateLimiterTest {
    @Test
    void limitsPerIpAndRouteWithoutEvictingActiveCounters() {
        AtomicLong time = new AtomicLong();
        var limiter = new AuthRateLimiter(2, time::get);

        for (int i = 0; i < 10; i++) {
            assertEquals(0, limiter.retryAfter("127.0.0.1", "login"));
        }
        assertEquals(60, limiter.retryAfter("127.0.0.1", "login"));
        assertEquals(0, limiter.retryAfter("127.0.0.1", "register"));
        assertEquals(60, limiter.retryAfter("127.0.0.2", "login"));
        time.set(Duration.ofSeconds(59).toNanos());
        assertEquals(1, limiter.retryAfter("127.0.0.1", "login"));
        time.set(Duration.ofMinutes(1).toNanos());
        assertEquals(0, limiter.retryAfter("127.0.0.2", "login"));
        assertEquals(0, limiter.retryAfter("127.0.0.1", "login"));
    }
}
