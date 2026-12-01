package com.gamepulse.agent.infrastructure;

import com.gamepulse.agent.application.AgentProvisioning.Provisioned;
import com.gamepulse.agent.application.AgentProvisioning.Store;
import com.gamepulse.agent.domain.MonitoringConfig;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
class JpaAgentProvisioningStore implements Store {
    private final EntityManager entities;

    JpaAgentProvisioningStore(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public void insert(Provisioned records) {
        entities.persist(new AgentEntity(records.agent()));
        entities.persist(new MonitoringConfigEntity(records.config()));
    }

    @Override
    public void updateConfig(MonitoringConfig config) {
        entities.find(MonitoringConfigEntity.class, config.gameServerId()).update(config);
    }

    @Override
    public Provisioned read(UUID serverId) {
        AgentEntity agent = entities.createQuery("select a from AgentEntity a where a.gameServerId = :id", AgentEntity.class)
                .setParameter("id", serverId).getSingleResult();
        MonitoringConfigEntity config = entities.find(MonitoringConfigEntity.class, serverId);
        return new Provisioned(agent.toDomain(), config.toDomain());
    }
}
