package com.gamepulse.monitoring.infrastructure;

import com.gamepulse.monitoring.domain.Metrics.GameInterfaceStatus;
import com.gamepulse.monitoring.domain.Metrics.Observation;
import com.gamepulse.monitoring.domain.Metrics.Point;
import com.gamepulse.monitoring.domain.Metrics.RuntimeStatus;
import com.gamepulse.monitoring.domain.Metrics.Scope;
import com.gamepulse.monitoring.domain.Metrics.Source;
import com.gamepulse.monitoring.domain.Metrics.Type;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.gamepulse.monitoring.domain.Metrics.HISTORY_LIMIT;

@Repository
public class JdbcMetrics {
    private static final Logger LOG = LoggerFactory.getLogger(JdbcMetrics.class);

    private final JdbcTemplate jdbc;

    public JdbcMetrics(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean append(Scope scope, UUID owner, Map<Type, Double> values, UUID agentId,
                          Instant recordedAt, Instant receivedAt, int configVersion) {
        if (values.isEmpty()) {
            return false;
        }
        String column = column(scope);
        String createSeries = """
                INSERT INTO metric_series (%1$s, metric_type) VALUES (?, ?)
                ON CONFLICT (%1$s, metric_type) WHERE %1$s IS NOT NULL DO NOTHING
                """.formatted(column);
        jdbc.batchUpdate(createSeries, values.keySet().stream().map(type -> new Object[]{owner, type.name()}).toList());

        Map<Type, Long> series = jdbc.query(
                "SELECT id, metric_type FROM metric_series WHERE " + column + " = ?", rs -> {
                    var result = new EnumMap<Type, Long>(Type.class);
                    while (rs.next()) {
                        result.put(Type.valueOf(rs.getString("metric_type")), rs.getLong("id"));
                    }
                    return result;
                }, owner);
        var ordered = new ArrayList<>(values.entrySet());
        List<Object[]> samples = ordered.stream().map(entry -> new Object[]{
                series.get(entry.getKey()), utc(recordedAt), entry.getValue(), agentId, utc(receivedAt), configVersion
        }).toList();
        int[] inserted = jdbc.batchUpdate("""
                INSERT INTO metric_sample (series_id, recorded_at, value, source_agent_id, received_at, config_version)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (series_id, recorded_at) DO NOTHING
                """, samples);
        boolean changed = false;
        for (int i = 0; i < inserted.length; i++) {
            if (inserted[i] != 0) {
                changed = true;
                continue;
            }
            var entry = ordered.get(i);
            jdbc.query("""
                    SELECT value FROM metric_sample WHERE series_id = ? AND recorded_at = ?
                    """, rs -> {
                if (rs.next() && rs.getDouble(1) != entry.getValue()) {
                    LOG.warn("Conflicting measurement for series {} at {}", series.get(entry.getKey()), recordedAt);
                }
                return null;
            }, series.get(entry.getKey()), utc(recordedAt));
        }
        return changed;
    }

    public Source source(UUID hostId) {
        return jdbc.query("""
                SELECT s.agent_id, a.game_server_id, s.activated_at, s.recorded_at, s.received_at
                FROM host_metric_source s LEFT JOIN agent a ON a.id = s.agent_id WHERE s.host_id = ?
                """, rs -> rs.next() ? new Source(rs.getObject("agent_id", UUID.class),
                rs.getObject("game_server_id", UUID.class), instant(rs, "activated_at"),
                instant(rs, "recorded_at"), instant(rs, "received_at")) : null, hostId);
    }

    public void setSource(UUID hostId, UUID agentId, Instant activatedAt, Instant recordedAt, Instant receivedAt) {
        jdbc.update("""
                INSERT INTO host_metric_source (host_id, agent_id, activated_at, recorded_at, received_at)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (host_id) DO UPDATE SET agent_id = excluded.agent_id,
                activated_at = excluded.activated_at, recorded_at = excluded.recorded_at, received_at = excluded.received_at
                """, hostId, agentId, utc(activatedAt), utc(recordedAt), utc(receivedAt));
    }

    public void clearSource(UUID hostId, UUID agentId) {
        jdbc.update("UPDATE host_metric_source SET agent_id = NULL WHERE host_id = ? AND agent_id = ?", hostId, agentId);
    }

    public void observe(UUID serverId, Observation observation) {
        jdbc.update("""
                INSERT INTO runtime_observation (game_server_id, recorded_at, received_at, config_version, status, game_interface_status)
                VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (game_server_id) DO UPDATE SET
                recorded_at = excluded.recorded_at, received_at = excluded.received_at,
                config_version = excluded.config_version, status = excluded.status,
                game_interface_status = excluded.game_interface_status
                WHERE (runtime_observation.config_version, runtime_observation.recorded_at)
                    < (excluded.config_version, excluded.recorded_at)
                """, serverId, utc(observation.recordedAt()), utc(observation.receivedAt()),
                observation.configVersion(), observation.status().name(), observation.gameInterfaceStatus().name());
    }

    public Observation observation(UUID serverId) {
        return jdbc.query("SELECT * FROM runtime_observation WHERE game_server_id = ?",
                rs -> rs.next() ? new Observation(instant(rs, "recorded_at"), instant(rs, "received_at"),
                        rs.getInt("config_version"), RuntimeStatus.valueOf(rs.getString("status")),
                        GameInterfaceStatus.valueOf(rs.getString("game_interface_status"))) : null, serverId);
    }

    public Map<Type, Point> current(Scope scope, UUID owner, UUID source, int configVersion,
                                    Instant recordedSince, Instant receivedSince) {
        return jdbc.query("""
                SELECT s.metric_type, p.recorded_at, p.value
                FROM metric_series s
                CROSS JOIN LATERAL (
                    SELECT recorded_at, value FROM metric_sample p
                    WHERE p.series_id = s.id AND source_agent_id = ? AND config_version = ?
                      AND recorded_at >= ? AND received_at >= ?
                    ORDER BY recorded_at DESC LIMIT 1
                ) p WHERE s.%s = ?
                """.formatted(column(scope)), rs -> {
            var result = new EnumMap<Type, Point>(Type.class);
            while (rs.next()) {
                result.put(Type.valueOf(rs.getString("metric_type")), point(rs));
            }
            return result;
        }, source, configVersion, utc(recordedSince), utc(receivedSince), owner);
    }

    public List<Point> history(Scope scope, UUID owner, Type type, Instant from, Instant to) {
        return jdbc.query("""
                SELECT p.recorded_at, p.value FROM metric_series s JOIN metric_sample p ON p.series_id = s.id
                WHERE s.%s = ? AND s.metric_type = ? AND p.recorded_at >= ? AND p.recorded_at < ?
                ORDER BY p.recorded_at LIMIT ?
                """.formatted(column(scope)), (rs, row) -> point(rs),
                owner, type.name(), utc(from), utc(to), HISTORY_LIMIT + 1);
    }

    public int deleteExpired(Instant cutoff, int limit) {
        return jdbc.update("""
                WITH expired AS (
                    SELECT series_id, recorded_at FROM metric_sample WHERE recorded_at < ?
                    ORDER BY recorded_at LIMIT ? FOR UPDATE SKIP LOCKED
                )
                DELETE FROM metric_sample p USING expired e
                WHERE p.series_id = e.series_id AND p.recorded_at = e.recorded_at
                """, utc(cutoff), limit);
    }

    private static String column(Scope scope) {
        return scope == Scope.HOST ? "host_id" : "game_server_id";
    }

    private static Point point(ResultSet rs) throws SQLException {
        return new Point(instant(rs, "recorded_at"), rs.getDouble("value"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
