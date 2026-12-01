package com.gamepulse.agent.infrastructure;

import com.gamepulse.agent.domain.Agent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;
import java.time.Instant;

@Entity
@Table(name = "agent")
class AgentEntity {
    @Id
    private UUID id;
    @Column(name = "game_server_id", nullable = false)
    private UUID gameServerId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Agent.Status status;
    @Column(name = "credential_digest") private byte[] credentialDigest;
    @Column(name = "registered_at") private Instant registeredAt;
    @Column(name = "last_seen_at") private Instant lastSeenAt;
    @Column(name = "agent_version", length = 64) private String agentVersion;
    @Column(name = "applied_config_version") private Integer appliedConfigVersion;
    @Enumerated(EnumType.STRING)
    @Column(name = "config_status", length = 16) private Agent.ConfigStatus configStatus;

    protected AgentEntity() {
    }

    AgentEntity(Agent agent) {
        id = agent.id();
        gameServerId = agent.gameServerId();
        update(agent, null);
    }

    Agent toDomain() {
        return new Agent(id, gameServerId, status, registeredAt, lastSeenAt, agentVersion,
                appliedConfigVersion, configStatus);
    }

    byte[] credentialDigest() {
        return credentialDigest;
    }

    void update(Agent agent, byte[] digest) {
        status = agent.status();
        credentialDigest = digest;
        registeredAt = agent.registeredAt();
        lastSeenAt = agent.lastSeenAt();
        agentVersion = agent.agentVersion();
        appliedConfigVersion = agent.appliedConfigVersion();
        configStatus = agent.configStatus();
    }
}
