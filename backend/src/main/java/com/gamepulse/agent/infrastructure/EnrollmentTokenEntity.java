package com.gamepulse.agent.infrastructure;

import com.gamepulse.agent.application.AgentLifecycle.Enrollment;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "enrollment_token")
class EnrollmentTokenEntity {
    @Id private UUID id;
    @Column(name = "agent_id", nullable = false) private UUID agentId;
    @Column(nullable = false) private byte[] digest;
    @Column(name = "issued_at", nullable = false) private Instant issuedAt;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "consumed_at") private Instant consumedAt;
    @Column(name = "revoked_at") private Instant revokedAt;

    protected EnrollmentTokenEntity() { }

    EnrollmentTokenEntity(UUID agentId, byte[] digest, Instant now, Instant expires) {
        id = UUID.randomUUID();
        this.agentId = agentId;
        this.digest = digest;
        issuedAt = now;
        expiresAt = expires;
    }

    Enrollment toEnrollment() {
        return new Enrollment(id, agentId, expiresAt);
    }

    void consume(Instant now) {
        consumedAt = now;
    }
}
