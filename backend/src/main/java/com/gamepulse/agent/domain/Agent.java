package com.gamepulse.agent.domain;

import java.util.UUID;

public record Agent(UUID id, UUID gameServerId, Status status) {
    public enum Status { PENDING, ONLINE, OFFLINE, DISABLED }
}
