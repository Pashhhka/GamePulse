package com.gamepulse.inventory.api;

import com.gamepulse.bootstrap.InventoryOperations.ServerDetails;
import com.gamepulse.inventory.application.Inventory.Paging;
import com.gamepulse.inventory.domain.GameServer;
import com.gamepulse.inventory.domain.GameServer.GameType;
import com.gamepulse.inventory.domain.Host;
import com.gamepulse.inventory.domain.RuntimeSelection.Type;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

final class InventoryViews {
    private InventoryViews() {
    }

    record HostView(UUID id, String name, String description, Instant createdAt) {
        static HostView from(Host host) {
            return new HostView(host.id(), host.name(), host.description(), host.createdAt());
        }
    }

    record ServerSummary(UUID id, UUID hostId, String name, String description, GameType gameType, Instant createdAt) {
        static ServerSummary from(GameServer server) {
            return new ServerSummary(server.id(), server.hostId(), server.name(), server.description(),
                    server.gameType(), server.createdAt());
        }
    }

    record AgentView(UUID id, String status) {
    }

    record MinecraftView(String address, int port, boolean rconEnabled, Integer rconPort) {
    }

    record ConfigView(int version, int intervalSeconds, boolean monitoringEnabled, Type runtimeType,
                      Map<String, String> runtimeConfig, MinecraftView gameConfig, Instant updatedAt) {
    }

    record ServerView(UUID id, UUID hostId, String name, String description, GameType gameType, Instant createdAt,
                      AgentView agent, ConfigView monitoringConfig) {
        static ServerView from(ServerDetails details) {
            var server = details.server();
            var provisioning = details.provisioning();
            var agent = provisioning.agent();
            var config = provisioning.config();
            var game = config.gameConfig();
            String selectorField = server.runtime().type() == Type.DOCKER ? "containerName" : "unitName";
            var configuration = new ConfigView(config.version(), config.intervalSeconds(), config.monitoringEnabled(),
                    server.runtime().type(), Map.of(selectorField, server.runtime().selector()),
                    game == null ? null : new MinecraftView(game.address(), game.port(), game.rconEnabled(), game.rconPort()),
                    config.updatedAt());
            return new ServerView(server.id(), server.hostId(), server.name(), server.description(),
                    server.gameType(), server.createdAt(), new AgentView(agent.id(), agent.status().name()), configuration);
        }
    }

    record Page<T>(List<T> items, int page, int size, boolean hasNext) {
        static <D, T> Page<T> from(List<D> items, Paging paging, Function<D, T> mapping) {
            return new Page<>(items.stream().limit(paging.size()).map(mapping).toList(),
                    paging.page(), paging.size(), items.size() > paging.size());
        }
    }
}
