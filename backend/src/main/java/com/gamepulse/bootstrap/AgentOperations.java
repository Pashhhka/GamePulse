package com.gamepulse.bootstrap;

import com.gamepulse.agent.application.AgentFailure;
import com.gamepulse.agent.application.AgentLifecycle;
import com.gamepulse.agent.application.AgentLifecycle.EnrollInput;
import com.gamepulse.agent.application.AgentLifecycle.Heartbeat;
import com.gamepulse.agent.application.AgentLifecycle.LockedAgent;
import com.gamepulse.agent.application.AgentProvisioning;
import com.gamepulse.agent.application.AgentProvisioning.InitialSettings;
import com.gamepulse.agent.application.AgentTokens;
import com.gamepulse.agent.domain.Agent;
import com.gamepulse.agent.domain.MonitoringConfig;
import com.gamepulse.inventory.application.Inventory;
import com.gamepulse.inventory.application.Inventory.AgentTarget;
import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.inventory.domain.GameServer;
import com.gamepulse.inventory.domain.RuntimeSelection;
import com.gamepulse.monitoring.domain.Metrics.GameInterfaceStatus;
import com.gamepulse.monitoring.domain.Metrics.Observation;
import com.gamepulse.monitoring.domain.Metrics.Packet;
import com.gamepulse.monitoring.domain.Metrics.Scope;
import com.gamepulse.monitoring.domain.Metrics.Source;
import com.gamepulse.monitoring.domain.SourceSelection;
import com.gamepulse.monitoring.infrastructure.JdbcMetrics;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import static com.gamepulse.agent.application.AgentFailure.Reason.*;

@Component
public class AgentOperations {
    public record Configuration(GameServer server, MonitoringConfig config) { }
    public record ConfigurationChange(RuntimeSelection selection, InitialSettings settings, boolean enabled) { }
    public record Control(int desiredConfigVersion, boolean monitoringEnabled) { }
    public record MetricsAccepted(boolean accepted, int desiredConfigVersion, boolean monitoringEnabled) { }
    public record EnrollmentResult(AgentLifecycle.Connected connected, Configuration config) { }

    private final Inventory inventory;
    private final AgentProvisioning provisioning;
    private final AgentLifecycle lifecycle;
    private final JdbcMetrics metrics;
    private final Clock clock;
    private final TransactionTemplate transaction;

    AgentOperations(Inventory inventory, AgentProvisioning provisioning, AgentLifecycle lifecycle,
                    JdbcMetrics metrics, Clock clock, PlatformTransactionManager manager) {
        this.inventory = inventory;
        this.provisioning = provisioning;
        this.lifecycle = lifecycle;
        this.metrics = metrics;
        this.clock = clock;
        transaction = new TransactionTemplate(manager);
    }

    public Agent view(UUID owner, UUID serverId) {
        return transaction.execute(tx -> {
            inventory.lockForAgent(owner, serverId);
            return lifecycle.lock(serverId).agent().at(now());
        });
    }

    public AgentLifecycle.Issued issue(UUID owner, UUID serverId, Consumer<UUID> limit) {
        return transaction.execute(tx -> {
            inventory.lockForAgent(owner, serverId);
            LockedAgent agent = lifecycle.lock(serverId);
            limit.accept(agent.agent().id());
            return lifecycle.issue(agent, now());
        });
    }

    public void revoke(UUID owner, UUID serverId) {
        transaction.executeWithoutResult(tx -> {
            AgentTarget target = inventory.lockForAgent(owner, serverId);
            LockedAgent agent = lifecycle.lock(serverId);
            lifecycle.revoke(agent, now());
            metrics.clearSource(target.server().hostId(), agent.agent().id());
        });
    }

    public Configuration viewConfig(UUID owner, UUID serverId) {
        return transaction.execute(tx -> {
            AgentTarget target = inventory.lockForAgent(owner, serverId);
            lifecycle.lock(serverId);
            return config(target.server());
        });
    }

    public Configuration updateConfig(UUID owner, UUID serverId, IntSupplier expectedVersion,
                                      Supplier<ConfigurationChange> change) {
        return transaction.execute(tx -> {
            AgentTarget target = inventory.lockForAgent(owner, serverId);
            LockedAgent agent = lifecycle.lock(serverId);
            GameServer server = target.server();
            MonitoringConfig current = provisioning.read(serverId).config();
            if (current.version() != expectedVersion.getAsInt()) {
                throw new AgentFailure(CONFIG_VERSION_CONFLICT);
            }
            ConfigurationChange requested = change.get();
            MonitoringConfig config = provisioning.change(current, server.gameType() == GameServer.GameType.MINECRAFT,
                    requested.settings(), requested.enabled(), !server.runtime().equals(requested.selection()), now());
            if (!config.monitoringEnabled() || !server.runtime().equals(requested.selection())) {
                metrics.clearSource(server.hostId(), agent.agent().id());
            }
            return new Configuration(inventory.changeRuntime(server, requested.selection()), config);
        });
    }

    public EnrollmentResult enroll(String token, EnrollInput input) {
        byte[] digest = AgentTokens.digest(token, INVALID_ENROLLMENT_TOKEN);
        return transaction.execute(tx -> {
            UUID server = lifecycle.enrollmentServer(digest);
            AgentTarget target = lockAuthenticatedTarget(server, INVALID_ENROLLMENT_TOKEN);
            LockedAgent agent = lifecycle.lock(server);
            Instant now = now();
            var record = lifecycle.authorizeEnrollment(agent, digest, now);
            lifecycle.validate(input);
            inventory.bindMachine(target, input.machineId(), input.hostname(), input.os());
            return new EnrollmentResult(lifecycle.connect(agent, record, input, now), config(target.server()));
        });
    }

    public Control control(String token, Heartbeat heartbeat) {
        Configuration config = authenticatedCall(token, heartbeat);
        return new Control(config.config().version(), config.config().monitoringEnabled());
    }

    public Configuration agentConfig(String token) {
        return authenticatedCall(token, null);
    }

    public MetricsAccepted metrics(String token, Packet packet) {
        byte[] digest = AgentTokens.digest(token, INVALID_AGENT_TOKEN);
        Instant receivedAt = now();
        return transaction.execute(tx -> {
            UUID serverId = lifecycle.credentialServer(digest);
            GameServer server = lockAuthenticatedTarget(serverId, INVALID_AGENT_TOKEN).server();
            LockedAgent locked = lifecycle.lock(serverId);
            lifecycle.authenticate(locked, digest);
            MonitoringConfig config = provisioning.read(serverId).config();
            if (!config.monitoringEnabled()) {
                throw new AgentFailure(MONITORING_PAUSED);
            }
            if (packet.configVersion() != config.version()) {
                throw new AgentFailure(CONFIG_VERSION_MISMATCH);
            }
            Instant recordedAt = packet.collectedAt();
            if (recordedAt.isBefore(receivedAt.minusSeconds(120)) || recordedAt.isAfter(receivedAt.plusSeconds(30))
                    || !matchesGameType(server.gameType(), packet)) {
                throw new AgentFailure(INVALID_REQUEST);
            }
            Agent agent = locked.agent();
            persistHost(server.hostId(), agent, config, packet, receivedAt);
            metrics.append(Scope.RUNTIME, serverId, packet.runtime(), agent.id(), recordedAt, receivedAt, config.version());
            if (!packet.game().isEmpty()) {
                var previous = metrics.observation(serverId);
                if (previous == null || !recordedAt.equals(previous.recordedAt())) {
                    metrics.append(Scope.GAME, serverId, packet.game(), agent.id(), recordedAt, receivedAt, config.version());
                }
            }
            metrics.observe(serverId, new Observation(recordedAt, receivedAt, config.version(),
                    packet.runtimeStatus(), packet.gameInterfaceStatus()));
            return new MetricsAccepted(true, config.version(), true);
        });
    }

    private static boolean matchesGameType(GameServer.GameType gameType, Packet packet) {
        var status = packet.gameInterfaceStatus();
        return (gameType == GameServer.GameType.GENERIC) == (status == GameInterfaceStatus.NOT_APPLICABLE)
                && (packet.game().isEmpty() || status == GameInterfaceStatus.AVAILABLE);
    }

    private void persistHost(UUID hostId, Agent agent, MonitoringConfig config, Packet packet, Instant receivedAt) {
        if (packet.host().isEmpty()) {
            return;
        }
        Instant now = now();
        Instant recordedAt = packet.collectedAt();
        Source previous = metrics.source(hostId);
        boolean active = isActive(previous, now);
        boolean senderAvailable = agent.at(now).status() == Agent.Status.ONLINE;
        boolean fresh = SourceSelection.fresh(now, config.intervalSeconds(), recordedAt, receivedAt);
        if (!SourceSelection.mayStore(previous, active, agent.id(), recordedAt, senderAvailable, fresh)) {
            return;
        }
        boolean inserted = metrics.append(Scope.HOST, hostId, packet.host(), agent.id(), recordedAt, receivedAt, config.version());
        if (inserted && (!active || recordedAt.isAfter(previous.recordedAt()))) {
            metrics.setSource(hostId, agent.id(), active ? previous.activatedAt() : recordedAt, recordedAt, receivedAt);
        }
    }

    private boolean isActive(Source source, Instant now) {
        if (source == null || source.serverId() == null) {
            return false;
        }
        var previous = provisioning.read(source.serverId());
        return previous.agent().at(now).status() == Agent.Status.ONLINE && previous.config().monitoringEnabled()
                && SourceSelection.fresh(now, previous.config().intervalSeconds(), source.recordedAt(), source.receivedAt());
    }

    private Configuration authenticatedCall(String token, Heartbeat heartbeat) {
        byte[] digest = AgentTokens.digest(token, INVALID_AGENT_TOKEN);
        return transaction.execute(tx -> {
            UUID server = lifecycle.credentialServer(digest);
            AgentTarget target = lockAuthenticatedTarget(server, INVALID_AGENT_TOKEN);
            LockedAgent agent = lifecycle.lock(server);
            lifecycle.authenticate(agent, digest);
            Configuration config = config(target.server());
            lifecycle.heartbeat(agent, heartbeat, config.config().version(), now());
            return config;
        });
    }

    private AgentTarget lockAuthenticatedTarget(UUID server, AgentFailure.Reason invalid) {
        try {
            return inventory.lockForAgent(null, server);
        } catch (InventoryFailure missing) {
            if (missing.reason() == InventoryFailure.Reason.RESOURCE_NOT_FOUND) {
                throw new AgentFailure(invalid);
            }
            throw missing;
        }
    }

    private Configuration config(GameServer server) {
        return new Configuration(server, provisioning.read(server.id()).config());
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
