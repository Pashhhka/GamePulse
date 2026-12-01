package com.gamepulse;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.locations=classpath:db/test-migration",
        "server.address=127.0.0.1"
})
class BackendIT {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-trixie");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void reportsHealthyWithPostgresAvailable() throws Exception {
        HttpResponse<String> response = get("/actuator/health", "application/json");

        assertEquals(200, response.statusCode());
        assertEquals("UP", JsonMapper.shared().readTree(response.body()).path("status").asString());
    }

    @Test
    void appliesTestMigrationOnce() {
        assertEquals(1, jdbc.queryForObject("SELECT 1", Integer.class));
        assertEquals(0, flyway.migrate().migrationsExecuted);
        Integer successfulMigrations = jdbc.queryForObject("""
                SELECT count(*) FROM flyway_schema_history WHERE version = '1' AND success
                """, Integer.class);
        assertEquals(1, successfulMigrations);
    }

    @Test
    void swaggerUsesThePackagedContract() throws Exception {
        HttpResponse<String> specification = get("/openapi.yaml", "application/yaml");
        HttpResponse<String> ui = get("/swagger-ui/index.html", "text/html");
        HttpResponse<String> settings = get("/v3/api-docs/swagger-config", "application/json");

        assertEquals(200, specification.statusCode());
        assertEquals(new ClassPathResource("contracts/openapi.yaml").getContentAsString(StandardCharsets.UTF_8),
                specification.body());
        assertEquals(200, ui.statusCode());
        assertTrue(ui.body().contains("Swagger UI"));
        assertEquals(200, settings.statusCode());
        assertEquals("/openapi.yaml", JsonMapper.shared().readTree(settings.body()).path("url").asString());
        assertEquals(404, get("/v3/api-docs", "application/json").statusCode());
    }

    private HttpResponse<String> get(String path, String accept) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", accept)
                .timeout(Duration.ofSeconds(10))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }
}
