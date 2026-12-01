package com.gamepulse.agent.infrastructure;

import com.gamepulse.agent.application.AgentLifecycle.Enrollment;
import com.gamepulse.agent.application.AgentLifecycle.LockedAgent;
import com.gamepulse.agent.application.AgentLifecycle.Store;
import com.gamepulse.agent.domain.Agent;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Repository
class JpaAgentLifecycleStore implements Store {
    private final EntityManager entities;

    JpaAgentLifecycleStore(EntityManager entities) {
        this.entities = entities;
    }

    @Override
    public Optional<UUID> findEnrollmentServer(byte[] digest) {
        return entities.createQuery("""
                select a.gameServerId from EnrollmentTokenEntity e, AgentEntity a
                where e.agentId = a.id and e.digest = :digest
                    and e.consumedAt is null and e.revokedAt is null
                """, UUID.class).setParameter("digest", digest).getResultList().stream().findFirst();
    }

    @Override
    public Optional<UUID> findCredentialServer(byte[] digest) {
        return entities.createQuery("select a.gameServerId from AgentEntity a where a.credentialDigest = :digest", UUID.class)
                .setParameter("digest", digest).getResultList().stream().findFirst();
    }

    @Override
    public Optional<LockedAgent> lock(UUID serverId) {
        return entities.createQuery("select a from AgentEntity a where a.gameServerId = :id", AgentEntity.class)
                .setParameter("id", serverId).setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList().stream().findFirst().map(a -> new LockedAgent(a.toDomain(), a.credentialDigest()));
    }

    @Override
    public Optional<Enrollment> lockPendingEnrollment(UUID agentId, byte[] digest) {
        return entities.createQuery("""
                select e from EnrollmentTokenEntity e where e.agentId = :agent and e.digest = :digest
                    and e.consumedAt is null and e.revokedAt is null
                """, EnrollmentTokenEntity.class).setParameter("agent", agentId).setParameter("digest", digest)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE).getResultList().stream().findFirst()
                .map(EnrollmentTokenEntity::toEnrollment);
    }

    @Override
    public void invalidatePending(UUID agentId, Instant now) {
        entities.createQuery("""
                update EnrollmentTokenEntity e set e.revokedAt = :now where e.agentId = :agent
                    and e.consumedAt is null and e.revokedAt is null
                """).setParameter("now", now).setParameter("agent", agentId).executeUpdate();
    }

    @Override
    public void insertEnrollment(UUID agentId, byte[] digest, Instant now, Instant expires) {
        entities.persist(new EnrollmentTokenEntity(agentId, digest, now, expires));
    }

    @Override
    public void consume(UUID enrollmentId, Instant now) {
        entities.find(EnrollmentTokenEntity.class, enrollmentId).consume(now);
    }

    @Override
    public void update(Agent agent, byte[] digest) {
        entities.find(AgentEntity.class, agent.id()).update(agent, digest);
    }
}
