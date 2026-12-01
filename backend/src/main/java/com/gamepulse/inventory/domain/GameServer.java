package com.gamepulse.inventory.domain;

import java.time.Instant;
import java.util.UUID;

public record GameServer(UUID id, UUID hostId, String name, String description, GameType gameType,
                         RuntimeSelection runtime, Instant createdAt) {
    public enum GameType { GENERIC, MINECRAFT }
}
