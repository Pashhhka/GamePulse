package com.gamepulse.inventory.domain;

import com.gamepulse.inventory.domain.RuntimeSelection.InvalidSelector;
import com.gamepulse.inventory.domain.RuntimeSelection.Type;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RuntimeSelectionTest {
    @ParameterizedTest
    @ValueSource(ints = {2, 255})
    void acceptsDockerBoundaryAndKeepsCase(int length) {
        String value = "A" + "b".repeat(length - 1);
        assertEquals(value, new RuntimeSelection(Type.DOCKER, " " + value + " ").selector());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 256})
    void rejectsInvalidDockerLength(int length) {
        assertThrows(InvalidSelector.class, () -> new RuntimeSelection(Type.DOCKER, "A".repeat(length)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "mc/one", "mc*", "-mc", "мс", "mc one"})
    void rejectsInvalidDockerNames(String value) {
        assertThrows(InvalidSelector.class, () -> new RuntimeSelection(Type.DOCKER, value));
    }

    @Test
    void acceptsConcreteSystemdInstance() {
        assertEquals("minecraft@Survival.service",
                new RuntimeSelection(Type.SYSTEMD, " minecraft@Survival.service ").selector());
    }

    @ParameterizedTest
    @ValueSource(strings = {"minecraft@.service", "minecraft@@one.service", "/etc/minecraft.service",
            "minecraft?.service", "minecraft.timer", "minecraft", ".service"})
    void rejectsUnsupportedSystemdNames(String value) {
        assertThrows(InvalidSelector.class, () -> new RuntimeSelection(Type.SYSTEMD, value));
    }
}
