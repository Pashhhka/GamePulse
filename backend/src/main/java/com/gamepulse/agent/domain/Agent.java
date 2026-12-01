package com.gamepulse.agent.domain;

import java.time.Instant;
import java.util.UUID;

public record Agent(UUID id, UUID gameServerId, Status status, Instant registeredAt, Instant lastSeenAt,
                    String agentVersion, Integer appliedConfigVersion, ConfigStatus configStatus) {
    public enum Status { PENDING, ONLINE, OFFLINE, REVOKED }
    public enum ConfigStatus { APPLIED, FAILED }

    public Agent(UUID id, UUID gameServerId, Status status) {
        this(id, gameServerId, status, null, null, null, null, null);
    }

    public Agent at(Instant now) {
        if ((status == Status.ONLINE || status == Status.OFFLINE) && lastSeenAt != null) {
            Status availability = now.isAfter(lastSeenAt.plusSeconds(45)) ? Status.OFFLINE : Status.ONLINE;
            return new Agent(id, gameServerId, availability, registeredAt, lastSeenAt, agentVersion,
                    appliedConfigVersion, configStatus);
        }
        return this;
    }

    public Agent connected(String version, Instant now) {
        return new Agent(id, gameServerId, Status.ONLINE, now, now, version, null, null);
    }

    public Agent seen(String version, Integer applied, ConfigStatus result, Instant now) {
        return new Agent(id, gameServerId, Status.ONLINE, registeredAt, now, version, applied, result);
    }

    public Agent withStatus(Status next) {
        return new Agent(id, gameServerId, next, registeredAt, lastSeenAt, agentVersion, appliedConfigVersion, configStatus);
    }
}
