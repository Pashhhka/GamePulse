package com.gamepulse;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OpenApiContractTest {
    @Test
    void packagesOpenApi31WithHealthAndIdentityOperations() throws Exception {
        Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
        try (InputStream input = new ClassPathResource("contracts/openapi.yaml").getInputStream()) {
            Map<?, ?> specification = yaml.load(input);
            assertEquals("3.1.0", specification.get("openapi"));

            Map<?, ?> paths = (Map<?, ?>) specification.get("paths");
            assertEquals(Set.of("/actuator/health", "/api/v1/auth/register", "/api/v1/auth/login",
                    "/api/v1/auth/me"), paths.keySet());

            Map<?, ?> health = (Map<?, ?>) paths.get("/actuator/health");
            Map<?, ?> operation = (Map<?, ?>) health.get("get");
            Map<?, ?> responses = (Map<?, ?>) operation.get("responses");
            assertEquals(Set.of("200", "503"), responses.keySet());
        }
    }
}
