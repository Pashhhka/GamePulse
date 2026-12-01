package com.gamepulse;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OpenApiContractTest {
    @Test
    void packagesOpenApi31WithImplementedAndMonitoringOperations() throws Exception {
        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        try (InputStream input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            Map<?, ?> specification = yaml.load(input);
            assertEquals("3.1.0", specification.get("openapi"));

            Map<?, ?> paths = (Map<?, ?>) specification.get("paths");
            assertEquals(Set.of("/actuator/health", "/api/v1/auth/register", "/api/v1/auth/login",
                    "/api/v1/auth/me", "/api/v1/hosts", "/api/v1/hosts/{hostId}",
                    "/api/v1/hosts/{hostId}/game-servers", "/api/v1/game-servers/{serverId}",
                    "/api/v1/game-servers/{serverId}/agent", "/api/v1/game-servers/{serverId}/agent/enrollment-token",
                    "/api/v1/game-servers/{serverId}/agent/revoke", "/api/v1/game-servers/{serverId}/config",
                    "/api/v1/agent/enroll", "/api/v1/agent/control", "/api/v1/agent/config", "/api/v1/agent/metrics",
                    "/api/v1/hosts/{hostId}/metrics/current", "/api/v1/hosts/{hostId}/metrics/history",
                    "/api/v1/game-servers/{serverId}/metrics/current", "/api/v1/game-servers/{serverId}/metrics/history"),
                    paths.keySet());

            Map<?, ?> health = (Map<?, ?>) paths.get("/actuator/health");
            Map<?, ?> operation = (Map<?, ?>) health.get("get");
            Map<?, ?> responses = (Map<?, ?>) operation.get("responses");
            assertEquals(Set.of("200", "503"), responses.keySet());

            Map<?, ?> components = (Map<?, ?>) specification.get("components");
            Map<?, ?> schemas = (Map<?, ?>) components.get("schemas");
            Map<?, ?> docker = (Map<?, ?>) schemas.get("DockerRuntime");
            Map<?, ?> dockerProperties = (Map<?, ?>) docker.get("properties");
            Map<?, ?> selector = (Map<?, ?>) dockerProperties.get("containerName");
            assertEquals(2, selector.get("minLength"));
            assertEquals(255, selector.get("maxLength"));
            assertEquals("^[a-zA-Z0-9][a-zA-Z0-9_.-]+$", selector.get("pattern"));
            Map<?, ?> initialConfig = (Map<?, ?>) schemas.get("InitialMonitoringConfig");
            Map<?, ?> dockerConfig = (Map<?, ?>) initialConfig.get("then");
            Map<?, ?> configProperties = (Map<?, ?>) dockerConfig.get("properties");
            Map<?, ?> runtimeConfig = (Map<?, ?>) configProperties.get("runtimeConfig");
            Map<?, ?> runtimeProperties = (Map<?, ?>) runtimeConfig.get("properties");
            Map<?, ?> inputSelector = (Map<?, ?>) runtimeProperties.get("containerName");
            Pattern inputPattern = Pattern.compile((String) inputSelector.get("pattern"));
            for (int length : new int[] {1, 2, 255, 256}) {
                assertEquals(length >= 2 && length <= 255,
                        inputPattern.matcher(" " + "A".repeat(length) + " ").matches());
            }
        }
    }
}
