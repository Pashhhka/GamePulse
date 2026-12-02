package com.gamepulse.monitoring.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Metrics {
    public static final int HISTORY_LIMIT = 121_000;
    public static final long MAX_BYTES = 1L << 53;

    public enum Scope { HOST, RUNTIME }
    public enum RuntimeStatus { RUNNING, STOPPED, UNKNOWN }
    public enum Type {
        CPU_USAGE("cpuUsage"), MEMORY_USED_BYTES("memoryUsedBytes"), MEMORY_TOTAL_BYTES("memoryTotalBytes"),
        DISK_USED_BYTES("diskUsedBytes"), DISK_TOTAL_BYTES("diskTotalBytes");

        private final String field;

        Type(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }

        public boolean supports(Scope scope) {
            return scope == Scope.HOST || this == CPU_USAGE || this == MEMORY_USED_BYTES;
        }
    }

    public record Packet(int configVersion, Instant collectedAt, Map<Type, Double> host,
                         Map<Type, Double> runtime, RuntimeStatus runtimeStatus) { }
    public record Source(UUID agentId, UUID serverId, Instant activatedAt, Instant recordedAt, Instant receivedAt) { }
    public record Observation(Instant recordedAt, Instant receivedAt, int configVersion, RuntimeStatus status) { }
    public record Point(Instant recordedAt, double value) { }
    public record CurrentMetric(Type metricType, Double value, Instant recordedAt) { }
    public record HostCurrent(UUID activeSourceAgentId, List<CurrentMetric> metrics) { }
    public record RuntimeCurrent(RuntimeStatus runtimeStatus, String gameInterfaceStatus, List<CurrentMetric> metrics) { }
    public record History(Type metricType, List<Point> points) { }

    private Metrics() { }
}
