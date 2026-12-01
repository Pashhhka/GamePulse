package com.gamepulse.identity.application;

import com.gamepulse.identity.domain.User;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static com.gamepulse.identity.application.IdentityFailure.Reason.*;

public final class IdentityService {
    public static final int TOKEN_LIFETIME_SECONDS = 3600;

    public record Account(User user, String passwordHash) {
        @Override
        public String toString() {
            return "Account[userId=" + user.id() + "]";
        }
    }

    public interface Accounts {
        void insert(Account account);
        Optional<Account> findByEmail(String email);
        Optional<User> findById(UUID id);
    }

    public interface Passwords {
        String hash(String password);
        boolean matches(String password, String hash);
        String dummyHash();
    }

    public interface Tokens {
        String issue(UUID userId);
    }

    private final Accounts accounts;
    private final Passwords passwords;
    private final Tokens tokens;
    private final Clock clock;

    public IdentityService(Accounts accounts, Passwords passwords, Tokens tokens, Clock clock) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.tokens = tokens;
        this.clock = clock;
    }

    public User register(String name, String email, String password) {
        String cleanName = name == null ? null : name.strip();
        String cleanEmail = normalizeEmail(email);
        validateText(cleanName, 100);
        validateText(cleanEmail, 254);
        validatePassword(password);

        User user = new User(UUID.randomUUID(), cleanName, cleanEmail,
                clock.instant().truncatedTo(ChronoUnit.MICROS));
        accounts.insert(new Account(user, passwords.hash(password)));
        return user;
    }

    public String login(String email, String password) {
        String cleanEmail = normalizeEmail(email);
        validateText(cleanEmail, 254);
        validatePassword(password);

        Optional<Account> found = accounts.findByEmail(cleanEmail);
        String hash = found.map(Account::passwordHash).orElseGet(passwords::dummyHash);
        boolean matches = passwords.matches(password, hash);
        if (!matches || found.isEmpty()) {
            throw new IdentityFailure(INVALID_CREDENTIALS);
        }
        return tokens.issue(found.orElseThrow().user().id());
    }

    public User profile(UUID userId) {
        return accounts.findById(userId).orElseThrow(() -> new IdentityFailure(UNAUTHORIZED));
    }

    public static String normalizeEmail(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }

    private static void validateText(String value, int maximum) {
        if (value == null || value.isEmpty() || value.codePointCount(0, value.length()) > maximum
                || value.indexOf('\0') >= 0 || !StandardCharsets.UTF_8.newEncoder().canEncode(value)) {
            throw new IdentityFailure(INVALID_REQUEST);
        }
    }

    static void validatePassword(String password) {
        if (password == null || password.codePointCount(0, password.length()) < 12
                || !StandardCharsets.UTF_8.newEncoder().canEncode(password)
                || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IdentityFailure(INVALID_REQUEST);
        }
    }
}
