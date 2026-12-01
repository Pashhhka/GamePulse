package com.gamepulse.identity.infrastructure;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtKeyTest {
    @ParameterizedTest
    @ValueSource(strings = {"", "not-base64!", "c2hvcnQ="})
    void rejectsMissingMalformedAndShortSecret(String secret) {
        assertThrows(IllegalStateException.class, () -> new IdentityConfiguration().jwtKey(secret));
    }
}
