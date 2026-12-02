package com.gamepulse.monitoring.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SourceSelectionTest {
    private static final Instant NOW = Instant.parse("2026-12-02T00:00:00Z");
    private static final UUID FIRST = UUID.randomUUID();
    private static final UUID SECOND = UUID.randomUUID();
    private static final Metrics.Source SOURCE = new Metrics.Source(FIRST, UUID.randomUUID(),
            NOW.minusSeconds(10), NOW.minusSeconds(5), NOW.minusSeconds(4));

    @Test
    void checksBothTimesAtFreshnessBoundary() {
        Instant boundary = NOW.minusSeconds(15);
        assertTrue(SourceSelection.fresh(NOW, 5, boundary, boundary));
        assertFalse(SourceSelection.fresh(NOW, 5, boundary.minusNanos(1), NOW));
        assertFalse(SourceSelection.fresh(NOW, 5, NOW, boundary.minusNanos(1)));
    }

    @Test
    void keepsActiveSourceAndRequiresFreshMonotonicReplacement() {
        assertTrue(SourceSelection.mayStore(SOURCE, true, FIRST, NOW, true, true));
        assertFalse(SourceSelection.mayStore(SOURCE, true, SECOND, NOW, true, true));
        assertFalse(SourceSelection.mayStore(SOURCE, true, FIRST, SOURCE.activatedAt().minusSeconds(1), true, true));
        assertFalse(SourceSelection.mayStore(SOURCE, false, SECOND, SOURCE.recordedAt(), true, true));
        assertFalse(SourceSelection.mayStore(SOURCE, false, SECOND, NOW, false, true));
        assertFalse(SourceSelection.mayStore(SOURCE, false, SECOND, NOW, true, false));
        assertTrue(SourceSelection.mayStore(SOURCE, false, SECOND, NOW, true, true));
    }
}
