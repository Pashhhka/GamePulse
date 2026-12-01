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
    public record EnrollmentResult(AgentLifecycle.Connected connected, Configuration config) { }

    private final Inventory inventory;
    private final AgentProvisioning provisioning;
    private final AgentLifecycle lifecycle;
    private final Clock clock;
    private final TransactionTemplate transaction;

    AgentOperations(Inventory inventory, AgentProvisioning provisioning, AgentLifecycle lifecycle,
                    Clock clock, PlatformTransactionManager manager) {
        this.inventory = inventory;
        this.provisioning = provisioning;
        this.lifecycle = lifecycle;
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
            inventory.lockForAgent(owner, serverId);
            lifecycle.revoke(lifecycle.lock(serverId), now());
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
            lifecycle.lock(serverId);
            GameServer server = target.server();
            MonitoringConfig current = provisioning.read(serverId).config();
            if (current.version() != expectedVersion.getAsInt()) {
                throw new AgentFailure(CONFIG_VERSION_CONFLICT);
            }
            ConfigurationChange requested = change.get();
            MonitoringConfig config = provisioning.change(current, server.gameType() == GameServer.GameType.MINECRAFT,
                    requested.settings(), requested.enabled(), !server.runtime().equals(requested.selection()), now());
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
