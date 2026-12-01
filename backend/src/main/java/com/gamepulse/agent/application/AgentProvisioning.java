package com.gamepulse.agent.application;

import com.gamepulse.agent.domain.Agent;
import com.gamepulse.agent.domain.MonitoringConfig;
import com.gamepulse.agent.domain.MonitoringConfig.InvalidConfig;
import com.gamepulse.agent.domain.MonitoringConfig.MinecraftSettings;

import java.time.Instant;
import java.util.UUID;

public final class AgentProvisioning {
    public record MinecraftInput(String address, int port, boolean rconEnabled, Integer rconPort) {
    }

    public record InitialSettings(Integer intervalSeconds, MinecraftInput gameConfig) {
    }

    public static final class InvalidInitialSettings extends RuntimeException {
    }

    public record Provisioned(Agent agent, MonitoringConfig config) {
    }

    public interface Store {
        void insert(Provisioned records);
        Provisioned read(UUID serverId);
        void updateConfig(MonitoringConfig config);
    }

    private final Store store;

    public AgentProvisioning(Store store) {
        this.store = store;
    }

    public Provisioned create(UUID serverId, boolean minecraft, InitialSettings settings, Instant now) {
        int interval = settings.intervalSeconds() == null ? 15 : settings.intervalSeconds();
        if (interval < 5 || interval > 60 || minecraft != (settings.gameConfig() != null)) {
            throw new InvalidInitialSettings();
        }
        MinecraftSettings game = validateGame(settings.gameConfig());
        Provisioned records = new Provisioned(new Agent(UUID.randomUUID(), serverId, Agent.Status.PENDING),
                new MonitoringConfig(serverId, 1, interval, true, game, now));
        store.insert(records);
        return records;
    }

    public Provisioned read(UUID serverId) {
        return store.read(serverId);
    }

    public MonitoringConfig change(MonitoringConfig current, boolean minecraft, InitialSettings settings,
                                   boolean enabled, boolean selectorChanged, Instant now) {
        int interval = settings.intervalSeconds() == null ? 0 : settings.intervalSeconds();
        if (interval < 5 || interval > 60 || minecraft != (settings.gameConfig() != null)) {
            throw new InvalidInitialSettings();
        }
        MinecraftSettings game = validateGame(settings.gameConfig());
        if (!selectorChanged && interval == current.intervalSeconds() && enabled == current.monitoringEnabled()
                && java.util.Objects.equals(game, current.gameConfig())) {
            return current;
        }
        MonitoringConfig changed = new MonitoringConfig(current.gameServerId(), Math.incrementExact(current.version()),
                interval, enabled, game, now);
        store.updateConfig(changed);
        return changed;
    }

    private static MinecraftSettings validateGame(MinecraftInput input) {
        if (input == null) {
            return null;
        }
        try {
            return new MinecraftSettings(input.address(), input.port(), input.rconEnabled(), input.rconPort());
        } catch (InvalidConfig invalid) {
            throw new InvalidInitialSettings();
        }
    }
}
