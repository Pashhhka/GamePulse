package com.gamepulse.identity.infrastructure.persistence;

import com.gamepulse.identity.application.IdentityService.Account;
import com.gamepulse.identity.domain.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "app_user")
class UserEntity {
    @Id
    private UUID id;
    @Column(nullable = false, length = 254)
    private String email;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(name = "password_hash", nullable = false, length = 60)
    private String passwordHash;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected UserEntity() {
    }

    UserEntity(Account account) {
        User user = account.user();
        id = user.id();
        email = user.email();
        name = user.name();
        passwordHash = account.passwordHash();
        createdAt = user.createdAt();
    }

    User toUser() {
        return new User(id, name, email, createdAt);
    }

    Account toAccount() {
        return new Account(toUser(), passwordHash);
    }
}
