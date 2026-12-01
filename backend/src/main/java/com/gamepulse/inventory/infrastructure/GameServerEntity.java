package com.gamepulse.inventory.infrastructure;

import com.gamepulse.inventory.domain.GameServer;
import com.gamepulse.inventory.domain.GameServer.GameType;
import com.gamepulse.inventory.domain.RuntimeSelection;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "game_server")
class GameServerEntity {
    @Id
    private UUID id;
    @Column(name = "host_id", nullable = false)
    private UUID hostId;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(length = 1000)
    private String description;
    @Enumerated(EnumType.STRING)
    @Column(name = "game_type", nullable = false, length = 16)
    private GameType gameType;
    @Enumerated(EnumType.STRING)
    @Column(name = "runtime_type", nullable = false, length = 16)
    private RuntimeSelection.Type runtimeType;
    @Column(name = "normalized_selector", nullable = false, length = 255)
    private String selector;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected GameServerEntity() {
    }

    GameServerEntity(GameServer server) {
        id = server.id();
        hostId = server.hostId();
        gameType = server.gameType();
        runtimeType = server.runtime().type();
        selector = server.runtime().selector();
        createdAt = server.createdAt();
        update(server);
    }

    void update(GameServer server) {
        name = server.name();
        description = server.description();
    }

    GameServer toDomain() {
        return new GameServer(id, hostId, name, description, gameType,
                new RuntimeSelection(runtimeType, selector), createdAt);
    }

    void changeRuntime(RuntimeSelection runtime) {
        runtimeType = runtime.type();
        selector = runtime.selector();
    }
}
