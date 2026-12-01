package com.gamepulse.agent.domain;

import java.time.Instant;
import java.util.UUID;

public record MonitoringConfig(UUID gameServerId, int version, int intervalSeconds, boolean monitoringEnabled,
                               MinecraftSettings gameConfig, Instant updatedAt) {
    public record MinecraftSettings(String address, int port, boolean rconEnabled, Integer rconPort) {
        public MinecraftSettings {
            if (!("127.0.0.1".equals(address) || "::1".equals(address)) || !validPort(port)
                    || (rconEnabled ? rconPort == null || !validPort(rconPort) : rconPort != null)) {
                throw new InvalidConfig();
            }
        }

        private static boolean validPort(int port) {
            return port >= 1 && port <= 65535;
        }
    }

    public static final class InvalidConfig extends RuntimeException {
    }
}
