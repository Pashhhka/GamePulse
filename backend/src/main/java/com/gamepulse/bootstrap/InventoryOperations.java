package com.gamepulse.bootstrap;

import com.gamepulse.agent.application.AgentProvisioning;
import com.gamepulse.agent.application.AgentProvisioning.InitialSettings;
import com.gamepulse.agent.application.AgentProvisioning.Provisioned;
import com.gamepulse.inventory.application.Inventory;
import com.gamepulse.inventory.application.Inventory.MetadataPatch;
import com.gamepulse.inventory.domain.GameServer;
import com.gamepulse.inventory.domain.GameServer.GameType;
import com.gamepulse.inventory.domain.Host;
import com.gamepulse.inventory.domain.RuntimeSelection;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.time.Clock;

@Component
public class InventoryOperations {
    public record ServerDetails(GameServer server, Provisioned provisioning) {
    }

    private final Inventory inventory;
    private final AgentProvisioning provisioning;
    private final TransactionTemplate writes;
    private final TransactionTemplate snapshot;
    private final Clock clock;

    InventoryOperations(Inventory inventory, AgentProvisioning provisioning, PlatformTransactionManager manager, Clock clock) {
        this.inventory = inventory;
        this.provisioning = provisioning;
        this.clock = clock;
        this.writes = new TransactionTemplate(manager);
        this.snapshot = new TransactionTemplate(manager);
        this.snapshot.setReadOnly(true);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public Host createHost(UUID owner, String name, String description) {
        return writes.execute(status -> inventory.createHost(owner, name, description));
    }

    public Host patchHost(UUID owner, UUID id, MetadataPatch patch) {
        return writes.execute(status -> inventory.patchHost(owner, id, patch));
    }

    public void deleteHost(UUID owner, UUID id) {
        writes.executeWithoutResult(status -> inventory.deleteHost(owner, id));
    }

    public ServerDetails createServer(UUID owner, UUID hostId, String name, String description, GameType type,
                                      RuntimeSelection selection, InitialSettings settings) {
        return writes.execute(status -> {
            GameServer server = inventory.createServer(owner, hostId, name, description, type, selection);
            Provisioned initial = provisioning.create(server.id(), server.gameType() == GameType.MINECRAFT,
                    settings, server.createdAt());
            return new ServerDetails(server, initial);
        });
    }

    public ServerDetails server(UUID owner, UUID id) {
        return snapshot.execute(status -> details(inventory.server(owner, id)));
    }

    public ServerDetails patchServer(UUID owner, UUID id, MetadataPatch patch) {
        return writes.execute(status -> details(inventory.patchServer(owner, id, patch)));
    }

    public void deleteServer(UUID owner, UUID id) {
        writes.executeWithoutResult(status -> inventory.deleteServer(owner, id));
    }

    private ServerDetails details(GameServer server) {
        Provisioned records = provisioning.read(server.id());
        return new ServerDetails(server, new Provisioned(records.agent().at(clock.instant()), records.config()));
    }
}
