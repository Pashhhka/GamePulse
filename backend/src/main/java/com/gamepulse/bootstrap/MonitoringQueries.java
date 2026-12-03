package com.gamepulse.bootstrap;

import com.gamepulse.agent.application.AgentProvisioning;
import com.gamepulse.agent.domain.Agent;
import com.gamepulse.inventory.application.Inventory;
import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.inventory.domain.GameServer.GameType;
import com.gamepulse.monitoring.domain.Metrics.CurrentMetric;
import com.gamepulse.monitoring.domain.Metrics.GameInterfaceStatus;
import com.gamepulse.monitoring.domain.Metrics.History;
import com.gamepulse.monitoring.domain.Metrics.HostCurrent;
import com.gamepulse.monitoring.domain.Metrics.Point;
import com.gamepulse.monitoring.domain.Metrics.RuntimeCurrent;
import com.gamepulse.monitoring.domain.Metrics.RuntimeStatus;
import com.gamepulse.monitoring.domain.Metrics.Scope;
import com.gamepulse.monitoring.domain.Metrics.Type;
import com.gamepulse.monitoring.domain.SourceSelection;
import com.gamepulse.monitoring.infrastructure.JdbcMetrics;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.gamepulse.inventory.application.InventoryFailure.Reason.INVALID_REQUEST;
import static com.gamepulse.monitoring.domain.Metrics.HISTORY_LIMIT;

@Component
public class MonitoringQueries {
    private final Inventory inventory;
    private final AgentProvisioning provisioning;
    private final JdbcMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate snapshot;

    MonitoringQueries(Inventory inventory, AgentProvisioning provisioning, JdbcMetrics metrics, Clock clock,
                      PlatformTransactionManager manager) {
        this.inventory = inventory;
        this.provisioning = provisioning;
        this.metrics = metrics;
        this.clock = clock;
        snapshot = new TransactionTemplate(manager);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public HostCurrent host(UUID owner, UUID hostId) {
        return snapshot.execute(tx -> {
            inventory.host(owner, hostId);
            var source = metrics.source(hostId);
            if (source == null || source.serverId() == null) {
                return new HostCurrent(null, current(Scope.HOST, Map.of()));
            }
            var provisioned = provisioning.read(source.serverId());
            Instant now = clock.instant();
            if (!available(provisioned, now) || !SourceSelection.fresh(now, provisioned.config().intervalSeconds(),
                    source.recordedAt(), source.receivedAt())) {
                return new HostCurrent(null, current(Scope.HOST, Map.of()));
            }
            Instant cutoff = now.minusSeconds(3L * provisioned.config().intervalSeconds());
            var points = metrics.current(Scope.HOST, hostId, source.agentId(), provisioned.config().version(),
                    later(cutoff, source.activatedAt()), later(cutoff, provisioned.agent().registeredAt()));
            return new HostCurrent(source.agentId(), current(Scope.HOST, points));
        });
    }

    public RuntimeCurrent server(UUID owner, UUID serverId) {
        return snapshot.execute(tx -> {
            var server = inventory.server(owner, serverId);
            boolean minecraft = server.gameType() == GameType.MINECRAFT;
            var provisioned = provisioning.read(serverId);
            var observation = metrics.observation(serverId);
            Instant now = clock.instant();
            RuntimeStatus status = RuntimeStatus.UNKNOWN;
            var gameStatus = minecraft ? GameInterfaceStatus.UNKNOWN : GameInterfaceStatus.NOT_APPLICABLE;
            var points = new EnumMap<Type, Point>(Type.class);
            if (available(provisioned, now) && observation != null
                    && !observation.receivedAt().isBefore(provisioned.agent().registeredAt())
                    && observation.configVersion() == provisioned.config().version()
                    && SourceSelection.fresh(now, provisioned.config().intervalSeconds(),
                    observation.recordedAt(), observation.receivedAt())) {
                status = observation.status();
                gameStatus = observation.gameInterfaceStatus();
                boolean running = status == RuntimeStatus.RUNNING;
                boolean gameAvailable = gameStatus == GameInterfaceStatus.AVAILABLE;
                if (running || gameAvailable) {
                    Instant cutoff = now.minusSeconds(3L * provisioned.config().intervalSeconds());
                    var latest = metrics.current(Scope.RUNTIME, serverId, provisioned.agent().id(),
                            provisioned.config().version(), cutoff, later(cutoff, provisioned.agent().registeredAt()));
                    latest.forEach((type, point) -> {
                        if ((running && type.supports(Scope.RUNTIME))
                                || (gameAvailable && type.supports(Scope.GAME)
                                && point.recordedAt().equals(observation.recordedAt()))) {
                            points.put(type, point);
                        }
                    });
                }
            }
            var result = new ArrayList<>(current(Scope.RUNTIME, points));
            if (minecraft) {
                result.addAll(current(Scope.GAME, points));
            }
            return new RuntimeCurrent(status, gameStatus, result);
        });
    }

    public History history(UUID owner, Scope scope, UUID id, Type type, Instant from, Instant to) {
        return snapshot.execute(tx -> {
            if (scope == Scope.HOST) {
                inventory.host(owner, id);
            } else {
                var server = inventory.server(owner, id);
                if (server.gameType() == GameType.MINECRAFT && type.supports(Scope.GAME)) {
                    return queryHistory(Scope.GAME, id, type, from, to);
                }
            }
            return queryHistory(scope, id, type, from, to);
        });
    }

    private History queryHistory(Scope scope, UUID id, Type type, Instant from, Instant to) {
        if (!type.supports(scope) || !from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(7)) > 0) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        var points = metrics.history(scope, id, type, from, to);
        if (points.size() > HISTORY_LIMIT) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        return new History(type, points);
    }

    private static List<CurrentMetric> current(Scope scope, Map<Type, Point> points) {
        return Arrays.stream(Type.values()).filter(type -> type.supports(scope)).map(type -> {
            Point point = points.get(type);
            return point == null ? new CurrentMetric(type, null, null)
                    : new CurrentMetric(type, point.value(), point.recordedAt());
        }).toList();
    }

    private static boolean available(AgentProvisioning.Provisioned provisioned, Instant now) {
        return provisioned.agent().at(now).status() == Agent.Status.ONLINE && provisioned.config().monitoringEnabled();
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}
