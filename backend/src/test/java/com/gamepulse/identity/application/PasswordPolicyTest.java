package com.gamepulse.identity.application;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PasswordPolicyTest {
    @ParameterizedTest
    @ValueSource(strings = {"12345678901", "🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂"})
    void rejectsInvalidLength(String password) {
        assertThrows(IdentityFailure.class, () -> IdentityService.validatePassword(password));
    }

    @ParameterizedTest
    @ValueSource(strings = {"            ", "🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂🙂"})
    void acceptsWhitespaceAndExactly72Utf8Bytes(String password) {
        assertDoesNotThrow(() -> IdentityService.validatePassword(password));
    }
}
