package com.gamepulse.agent.infrastructure;

import com.gamepulse.agent.domain.Agent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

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

    protected AgentEntity() {
    }

    AgentEntity(Agent agent) {
        id = agent.id();
        gameServerId = agent.gameServerId();
        status = agent.status();
    }

    Agent toDomain() {
        return new Agent(id, gameServerId, status);
    }
}
