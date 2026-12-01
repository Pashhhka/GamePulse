package com.gamepulse.identity.infrastructure.persistence;

import com.gamepulse.identity.application.IdentityFailure;
import com.gamepulse.identity.application.IdentityService.Account;
import com.gamepulse.identity.application.IdentityService.Accounts;
import com.gamepulse.identity.domain.User;
import jakarta.persistence.EntityManager;
import org.postgresql.util.PSQLException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.UUID;

@Repository
class JpaAccounts implements Accounts {
    private final EntityManager entities;
    private final TransactionTemplate transactions;

    JpaAccounts(EntityManager entities, PlatformTransactionManager manager) {
        this.entities = entities;
        this.transactions = new TransactionTemplate(manager);
    }

    @Override
    public void insert(Account account) {
        try {
            transactions.executeWithoutResult(status -> {
                entities.persist(new UserEntity(account));
                entities.flush();
            });
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof PSQLException violation
                        && "23505".equals(violation.getSQLState())
                        && violation.getServerErrorMessage() != null
                        && "uk_app_user_email".equals(violation.getServerErrorMessage().getConstraint())) {
                    throw new IdentityFailure(IdentityFailure.Reason.EMAIL_ALREADY_EXISTS);
                }
            }
            throw failure;
        }
    }

    @Override
    public Optional<Account> findByEmail(String email) {
        return entities.createQuery("select u from UserEntity u where u.email = :email", UserEntity.class)
                .setParameter("email", email)
                .getResultList().stream().findFirst().map(UserEntity::toAccount);
    }

    @Override
    public Optional<User> findById(UUID id) {
        return Optional.ofNullable(entities.find(UserEntity.class, id)).map(UserEntity::toUser);
    }
}
