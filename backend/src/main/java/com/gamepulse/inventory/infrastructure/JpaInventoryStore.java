package com.gamepulse.inventory.infrastructure;

import com.gamepulse.inventory.application.Inventory.Paging;
import com.gamepulse.inventory.application.Inventory.AgentTarget;
import com.gamepulse.inventory.application.Inventory.Store;
import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.inventory.application.InventoryFailure.Reason;
import com.gamepulse.inventory.domain.GameServer;
import com.gamepulse.inventory.domain.Host;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.postgresql.util.PSQLException;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.gamepulse.inventory.application.InventoryFailure.Reason.*;

@Repository
class JpaInventoryStore implements Store {
    private static final String SERVER_OWNER = """
            exists (select 1 from HostEntity h where h.id = s.hostId and h.ownerId = :owner)
            """;
    private final EntityManager entities;

    JpaInventoryStore(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public List<Host> listHosts(UUID owner, Paging paging) {
        return entities.createQuery("""
                        select h from HostEntity h where h.ownerId = :owner order by h.createdAt desc, h.id desc
                        """, HostEntity.class)
                .setParameter("owner", owner).setFirstResult(paging.offset()).setMaxResults(paging.size() + 1)
                .getResultList().stream().map(HostEntity::toDomain).toList();
    }

    @Override
    public Optional<Host> findHost(UUID owner, UUID id, boolean lock) {
        var query = entities.createQuery("""
                        select h from HostEntity h where h.ownerId = :owner and h.id = :id
                        """, HostEntity.class).setParameter("owner", owner).setParameter("id", id);
        if (lock) {
            query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
        }
        return query.getResultList().stream().findFirst().map(HostEntity::toDomain);
    }

    @Override
    public void insertHost(Host host) {
        entities.persist(new HostEntity(host));
    }

    @Override
    public void updateHost(Host host) {
        entities.find(HostEntity.class, host.id()).update(host);
    }

    @Override
    public void deleteHost(UUID id) {
        entities.remove(entities.find(HostEntity.class, id));
        flush(HOST_NOT_EMPTY);
    }

    @Override
    public List<GameServer> listServers(UUID owner, UUID host, Paging paging) {
        return entities.createQuery("select s from GameServerEntity s where s.hostId = :host and "
                        + SERVER_OWNER + " order by s.createdAt desc, s.id desc", GameServerEntity.class)
                .setParameter("host", host).setParameter("owner", owner)
                .setFirstResult(paging.offset()).setMaxResults(paging.size() + 1)
                .getResultList().stream().map(GameServerEntity::toDomain).toList();
    }

    @Override
    public Optional<GameServer> findServer(UUID owner, UUID id, boolean lock) {
        var query = entities.createQuery("select s from GameServerEntity s where s.id = :id and "
                        + SERVER_OWNER, GameServerEntity.class).setParameter("owner", owner).setParameter("id", id);
        if (lock) {
            query.setLockMode(LockModeType.PESSIMISTIC_WRITE);
        }
        return query.getResultList().stream().findFirst().map(GameServerEntity::toDomain);
    }

    @Override
    public void insertServer(GameServer server) {
        entities.persist(new GameServerEntity(server));
        flush(RESOURCE_NOT_FOUND);
    }

    @Override
    public void updateServer(GameServer server) {
        entities.find(GameServerEntity.class, server.id()).update(server);
    }

    @Override
    public void deleteServer(UUID id) {
        entities.remove(entities.find(GameServerEntity.class, id));
    }

    @Override
    public Optional<AgentTarget> lockForAgent(UUID owner, UUID serverId) {
        String query = "select h.id from HostEntity h, GameServerEntity s where s.id = :server and s.hostId = h.id";
        var lookup = entities.createQuery(owner == null ? query : query + " and h.ownerId = :owner", UUID.class)
                .setParameter("server", serverId);
        if (owner != null) {
            lookup.setParameter("owner", owner);
        }
        return lookup.getResultList().stream().findFirst().flatMap(host -> {
            HostEntity lockedHost = entities.find(HostEntity.class, host, LockModeType.PESSIMISTIC_WRITE);
            if (lockedHost == null || (owner != null && !owner.equals(lockedHost.ownerId()))) {
                return Optional.empty();
            }
            return findServer(lockedHost.ownerId(), serverId, true)
                    .map(server -> new AgentTarget(server, lockedHost.machineId()));
        });
    }

    @Override
    public void bindMachine(UUID hostId, String machineId, String hostname, String os) {
        entities.find(HostEntity.class, hostId).bindMachine(machineId, hostname, os);
        flush(RESOURCE_NOT_FOUND);
    }

    @Override
    public void changeRuntime(GameServer server) {
        entities.find(GameServerEntity.class, server.id()).changeRuntime(server.runtime());
        flush(RESOURCE_NOT_FOUND);
    }

    private void flush(Reason hostConstraintFailure) {
        try {
            entities.flush();
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (!(cause instanceof PSQLException violation) || violation.getServerErrorMessage() == null) {
                    continue;
                }
                String constraint = violation.getServerErrorMessage().getConstraint();
                String state = violation.getSQLState();
                if ("fk_game_server_host".equals(constraint)
                        && ("23503".equals(state) || (hostConstraintFailure == HOST_NOT_EMPTY && "23001".equals(state)))) {
                    throw new InventoryFailure(hostConstraintFailure);
                }
                if ("23505".equals(state) && "uk_game_server_host_selector".equals(constraint)) {
                    throw new InventoryFailure(SELECTOR_ALREADY_EXISTS);
                }
                if ("23505".equals(state) && "uk_host_owner_machine_id".equals(constraint)) {
                    throw new InventoryFailure(MACHINE_ID_MISMATCH);
                }
            }
            throw failure;
        }
    }
}
