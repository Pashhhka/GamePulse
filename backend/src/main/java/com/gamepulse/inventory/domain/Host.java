package com.gamepulse.inventory.domain;

import java.time.Instant;
import java.util.UUID;

public record Host(UUID id, UUID ownerId, String name, String description, Instant createdAt) {
}
