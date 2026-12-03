package com.gamepulse.monitoring.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Metrics {
    public static final int HISTORY_LIMIT = 121_000;
    public static final long MAX_BYTES = 1L << 53;

    public enum Scope { HOST, RUNTIME, GAME }
    public enum RuntimeStatus { RUNNING, STOPPED, UNKNOWN }
    public enum GameInterfaceStatus { NOT_APPLICABLE, UNKNOWN, AVAILABLE, UNAVAILABLE }
    public enum Type {
        CPU_USAGE("cpuUsage"), MEMORY_USED_BYTES("memoryUsedBytes"), MEMORY_TOTAL_BYTES("memoryTotalBytes"),
        DISK_USED_BYTES("diskUsedBytes"), DISK_TOTAL_BYTES("diskTotalBytes"),
        PLAYERS_ONLINE("playersOnline"), PLAYERS_MAX("playersMax");

        private final String field;

        Type(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }

        public boolean supports(Scope scope) {
            return switch (this) {
                case CPU_USAGE, MEMORY_USED_BYTES -> scope != Scope.GAME;
                case MEMORY_TOTAL_BYTES, DISK_USED_BYTES, DISK_TOTAL_BYTES -> scope == Scope.HOST;
                case PLAYERS_ONLINE, PLAYERS_MAX -> scope == Scope.GAME;
            };
        }
    }

    public record Packet(int configVersion, Instant collectedAt, Map<Type, Double> host,
                         Map<Type, Double> runtime, Map<Type, Double> game,
                         RuntimeStatus runtimeStatus, GameInterfaceStatus gameInterfaceStatus) { }
    public record Source(UUID agentId, UUID serverId, Instant activatedAt, Instant recordedAt, Instant receivedAt) { }
    public record Observation(Instant recordedAt, Instant receivedAt, int configVersion,
                              RuntimeStatus status, GameInterfaceStatus gameInterfaceStatus) { }
    public record Point(Instant recordedAt, double value) { }
    public record CurrentMetric(Type metricType, Double value, Instant recordedAt) { }
    public record HostCurrent(UUID activeSourceAgentId, List<CurrentMetric> metrics) { }
    public record RuntimeCurrent(RuntimeStatus runtimeStatus, GameInterfaceStatus gameInterfaceStatus, List<CurrentMetric> metrics) { }
    public record History(Type metricType, List<Point> points) { }

    private Metrics() { }
}
