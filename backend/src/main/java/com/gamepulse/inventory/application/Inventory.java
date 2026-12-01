package com.gamepulse.inventory.application;

import com.gamepulse.inventory.domain.GameServer;
import com.gamepulse.inventory.domain.GameServer.GameType;
import com.gamepulse.inventory.domain.Host;
import com.gamepulse.inventory.domain.RuntimeSelection;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.gamepulse.inventory.application.InventoryFailure.Reason.INVALID_REQUEST;
import static com.gamepulse.inventory.application.InventoryFailure.Reason.RESOURCE_NOT_FOUND;

public final class Inventory {
    public record Paging(int page, int size) {
        public Paging {
            if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
                throw new InventoryFailure(INVALID_REQUEST);
            }
        }

        public int offset() {
            return page * size;
        }
    }

    public record MetadataPatch(String name, boolean descriptionPresent, String description) {
    }

    public record AgentTarget(GameServer server, String machineId) {
    }

    public interface Store {
        List<Host> listHosts(UUID ownerId, Paging paging);
        Optional<Host> findHost(UUID ownerId, UUID hostId, boolean lock);
        void insertHost(Host host);
        void updateHost(Host host);
        void deleteHost(UUID hostId);
        List<GameServer> listServers(UUID ownerId, UUID hostId, Paging paging);
        Optional<GameServer> findServer(UUID ownerId, UUID serverId, boolean lock);
        void insertServer(GameServer server);
        void updateServer(GameServer server);
        void deleteServer(UUID serverId);
        Optional<AgentTarget> lockForAgent(UUID owner, UUID serverId);
        void bindMachine(UUID hostId, String machineId, String hostname, String os);
        void changeRuntime(GameServer server);
    }

    private final Store store;
    private final Clock clock;

    public Inventory(Store store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public List<Host> listHosts(UUID owner, Paging paging) {
        return store.listHosts(owner, paging);
    }

    public Host host(UUID owner, UUID id) {
        return requireHost(owner, id, false);
    }

    public Host createHost(UUID owner, String name, String description) {
        Host host = new Host(UUID.randomUUID(), owner, name(name), description(description), now());
        store.insertHost(host);
        return host;
    }

    public Host patchHost(UUID owner, UUID id, MetadataPatch patch) {
        Host current = requireHost(owner, id, true);
        Host changed = new Host(current.id(), owner, patchedName(current.name(), patch),
                patchedDescription(current.description(), patch), current.createdAt());
        store.updateHost(changed);
        return changed;
    }

    public void deleteHost(UUID owner, UUID id) {
        requireHost(owner, id, true);
        store.deleteHost(id);
    }

    public List<GameServer> listServers(UUID owner, UUID hostId, Paging paging) {
        requireHost(owner, hostId, false);
        return store.listServers(owner, hostId, paging);
    }

    public GameServer server(UUID owner, UUID id) {
        return requireServer(owner, id, false);
    }

    public GameServer createServer(UUID owner, UUID hostId, String name, String description, GameType gameType,
                                   RuntimeSelection runtime) {
        requireHost(owner, hostId, false);
        GameServer server = new GameServer(UUID.randomUUID(), hostId, name(name), description(description),
                gameType, runtime, now());
        store.insertServer(server);
        return server;
    }

    public GameServer patchServer(UUID owner, UUID serverId, MetadataPatch patch) {
        GameServer current = requireServer(owner, serverId, true);
        GameServer changed = new GameServer(current.id(), current.hostId(), patchedName(current.name(), patch),
                patchedDescription(current.description(), patch), current.gameType(), current.runtime(), current.createdAt());
        store.updateServer(changed);
        return changed;
    }

    public void deleteServer(UUID owner, UUID id) {
        requireServer(owner, id, true);
        store.deleteServer(id);
    }

    public AgentTarget lockForAgent(UUID owner, UUID serverId) {
        return store.lockForAgent(owner, serverId).orElseThrow(() -> new InventoryFailure(RESOURCE_NOT_FOUND));
    }

    public void bindMachine(AgentTarget target, String machineId, String hostname, String os) {
        if (target.machineId() == null) {
            store.bindMachine(target.server().hostId(), machineId, hostname, os);
        } else if (!target.machineId().equals(machineId)) {
            throw new InventoryFailure(InventoryFailure.Reason.MACHINE_ID_MISMATCH);
        }
    }

    public GameServer changeRuntime(GameServer server, RuntimeSelection selection) {
        if (server.runtime().equals(selection)) {
            return server;
        }
        GameServer changed = new GameServer(server.id(), server.hostId(), server.name(), server.description(),
                server.gameType(), selection, server.createdAt());
        store.changeRuntime(changed);
        return changed;
    }

    private Host requireHost(UUID owner, UUID id, boolean lock) {
        return store.findHost(owner, id, lock).orElseThrow(() -> new InventoryFailure(RESOURCE_NOT_FOUND));
    }

    private GameServer requireServer(UUID owner, UUID id, boolean lock) {
        return store.findServer(owner, id, lock).orElseThrow(() -> new InventoryFailure(RESOURCE_NOT_FOUND));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static String patchedName(String current, MetadataPatch patch) {
        return patch.name() == null ? current : name(patch.name());
    }

    private static String patchedDescription(String current, MetadataPatch patch) {
        return patch.descriptionPresent() ? description(patch.description()) : current;
    }

    private static String name(String value) {
        String trimmed = value == null ? "" : value.strip();
        if (trimmed.isEmpty()) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        return checkedText(trimmed, 100);
    }

    private static String description(String value) {
        return value == null ? null : checkedText(value, 1000);
    }

    private static String checkedText(String value, int max) {
        if (value.codePointCount(0, value.length()) > max || value.indexOf(0) >= 0
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        return value;
    }
}
