package com.gamepulse.monitoring.domain;

import com.gamepulse.monitoring.domain.Metrics.Source;

import java.time.Instant;
import java.util.UUID;

public final class SourceSelection {
    private SourceSelection() { }

    public static boolean fresh(Instant now, int intervalSeconds, Instant recordedAt, Instant receivedAt) {
        Instant cutoff = now.minusSeconds(3L * intervalSeconds);
        return !recordedAt.isBefore(cutoff) && !receivedAt.isBefore(cutoff);
    }

    public static boolean mayStore(Source previous, boolean active, UUID sender, Instant recordedAt,
                                   boolean senderAvailable, boolean freshMeasurement) {
        if (active) {
            return previous.agentId().equals(sender) && !recordedAt.isBefore(previous.activatedAt());
        }
        return senderAvailable && freshMeasurement
                && (previous == null || recordedAt.isAfter(previous.recordedAt()));
    }
}
