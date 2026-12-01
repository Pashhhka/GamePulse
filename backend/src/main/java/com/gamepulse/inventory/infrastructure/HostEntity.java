package com.gamepulse.inventory.infrastructure;

import com.gamepulse.inventory.domain.Host;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "host")
class HostEntity {
    @Id
    private UUID id;
    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(length = 1000)
    private String description;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected HostEntity() {
    }

    HostEntity(Host host) {
        id = host.id();
        ownerId = host.ownerId();
        createdAt = host.createdAt();
        update(host);
    }

    void update(Host host) {
        name = host.name();
        description = host.description();
    }

    Host toDomain() {
        return new Host(id, ownerId, name, description, createdAt);
    }
}
