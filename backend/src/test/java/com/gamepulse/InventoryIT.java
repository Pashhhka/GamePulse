package com.gamepulse;

import com.gamepulse.identity.application.IdentityService.Tokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.address=127.0.0.1")
class InventoryIT {
    private static final String HOSTS = "/api/v1/hosts";
    private static final String SERVERS = "/api/v1/game-servers";
    private static final JsonMapper JSON = JsonMapper.shared();

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-trixie");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String key = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        registry.add("GAMEPULSE_JWT_SECRET", () -> key);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Tokens tokens;

    private String owner;
    private String other;

    @BeforeEach
    void createUsers() {
        owner = userToken();
        other = userToken();
    }

    @Test
    void protectsEveryRouteAndIsolatesOwnershipInAllOperations() throws Exception {
        var host = json(createHost(owner));
        String hostPath = HOSTS + "/" + host.path("id").asString();
        var server = json(send("POST", serversOf(hostPath), owner, docker("Main")));
        String serverPath = SERVERS + "/" + server.path("id").asString();

        List<Request> requests = List.of(
                new Request("GET", HOSTS, null), new Request("POST", HOSTS, Map.of("name", "Host")),
                new Request("GET", hostPath, null), new Request("PATCH", hostPath, Map.of("name", "Intruder")),
                new Request("DELETE", hostPath, null), new Request("GET", serversOf(hostPath), null),
                new Request("POST", serversOf(hostPath), docker("Foreign")),
                new Request("GET", serverPath, null), new Request("PATCH", serverPath, Map.of("name", "Intruder")),
                new Request("DELETE", serverPath, null));
        for (Request request : requests) {
            problem(send(request.method(), request.path(), null, request.body()), 401, "UNAUTHORIZED");
        }
        for (Request request : requests.subList(2, requests.size())) {
            problem(send(request.method(), request.path(), other, request.body()), 404, "RESOURCE_NOT_FOUND");
        }
        problem(send("GET", HOSTS + "/" + UUID.randomUUID(), other, null), 404, "RESOURCE_NOT_FOUND");
        assertEquals(0, json(send("GET", HOSTS, other, null)).path("items").size());
        assertEquals(host, json(send("GET", hostPath, owner, null)));
        assertEquals(server, json(send("GET", serverPath, owner, null)));
    }

    @Test
    void createsInitialRecordsAndPreservesMetadataPatchAndPagingSemantics() throws Exception {
        String hostPath = hostPath(owner);
        String second = hostPath(owner);
        var firstPage = json(send("GET", HOSTS + "?size=1", owner, null));
        var secondPage = json(send("GET", HOSTS + "?size=1&page=1", owner, null));
        assertTrue(firstPage.path("hasNext").asBoolean());
        assertFalse(secondPage.path("hasNext").asBoolean());
        Set<String> expected = Set.of(hostPath.substring(HOSTS.length() + 1), second.substring(HOSTS.length() + 1));
        assertEquals(expected, Set.of(firstPage.path("items").get(0).path("id").asString(),
                secondPage.path("items").get(0).path("id").asString()));
        problem(send("GET", HOSTS + "?size=101", owner, null), 400, "INVALID_REQUEST");
        problem(send("POST", HOSTS, owner, Map.of("name", "X", "ownerId", UUID.randomUUID())), 400, "INVALID_REQUEST");

        var updated = json(send("PATCH", hostPath, owner, Map.of("name", " Renamed ")));
        assertEquals("Renamed", updated.path("name").asString());
        assertEquals("Description", updated.path("description").asString());
        assertTrue(json(send("PATCH", hostPath, owner, JSON.readTree("{\"description\":null}")))
                .path("description").isNull());
        problem(send("PATCH", hostPath, owner, JSON.readTree("{\"name\":null}")), 400, "INVALID_REQUEST");

        var response = send("POST", serversOf(hostPath), owner, docker(" MainContainer "));
        assertEquals(201, response.statusCode());
        var server = json(response);
        String serverPath = SERVERS + "/" + server.path("id").asString();
        var config = server.path("monitoringConfig");
        assertEquals("PENDING", server.path("agent").path("status").asString());
        assertEquals(1, config.path("version").asInt());
        assertTrue(config.path("monitoringEnabled").asBoolean());
        assertEquals(15, config.path("intervalSeconds").asInt());
        assertEquals("MainContainer", config.path("runtimeConfig").path("containerName").asString());
        assertFalse(json(send("GET", serversOf(hostPath), owner, null)).path("items").get(0).has("agent"));
        for (String field : List.of("gameType", "hostId", "monitoringConfig", "unknown")) {
            problem(send("PATCH", serverPath, owner, Map.of(field, "unexpected")), 400, "INVALID_REQUEST");
        }
        var patched = json(send("PATCH", serverPath, owner, Map.of("name", "New name")));
        assertEquals("New name", patched.path("name").asString());
        assertEquals(config, patched.path("monitoringConfig"));
        assertTrue(json(send("PATCH", serverPath, owner, JSON.readTree("{\"description\":null}")))
                .path("description").isNull());

        problem(send("DELETE", hostPath, owner, null), 409, "HOST_NOT_EMPTY");
        assertEquals(204, send("DELETE", serverPath, owner, null).statusCode());
        UUID id = UUID.fromString(server.path("id").asString());
        for (String table : List.of("agent", "monitoring_config")) {
            assertEquals(0, jdbc.queryForObject("select count(*) from " + table + " where game_server_id = ?",
                    Integer.class, id));
        }
        assertEquals(204, send("DELETE", hostPath, owner, null).statusCode());
    }

    @Test
    void validatesDockerBoundariesAtHttpAndDatabaseAndMinecraftSettings() throws Exception {
        String host = hostPath(owner);
        UUID hostId = UUID.fromString(host.substring(HOSTS.length() + 1));
        for (int length : List.of(2, 255)) {
            String name = "A" + "x".repeat(length - 1);
            var response = send("POST", serversOf(host), owner, docker(" " + name + " "));
            assertEquals(201, response.statusCode());
            assertEquals(name, json(response).path("monitoringConfig").path("runtimeConfig")
                    .path("containerName").asString());
        }
        for (String invalid : List.of("A", "A".repeat(256), "one/two")) {
            problem(send("POST", serversOf(host), owner, docker(invalid)), 400, "INVALID_REQUEST");
            var failure = assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("""
                    insert into game_server (id, host_id, name, game_type, runtime_type, normalized_selector, created_at)
                    values (?, ?, 'Fixture', 'GENERIC', 'DOCKER', ?, now())
                    """, UUID.randomUUID(), hostId, invalid));
            var postgres = assertInstanceOf(PSQLException.class, failure.getMostSpecificCause());
            if (invalid.length() > 255) {
                assertEquals("22001", postgres.getSQLState());
            } else {
                assertEquals("23514", postgres.getSQLState());
                assertEquals("ck_game_server_selector", postgres.getServerErrorMessage().getConstraint());
            }
        }
        var minecraft = Map.of("name", "Minecraft", "gameType", "MINECRAFT", "monitoringConfig",
                Map.of("intervalSeconds", 60, "runtimeType", "SYSTEMD",
                        "runtimeConfig", Map.of("unitName", "minecraft@Survival.service"),
                        "gameConfig", Map.of("address", "::1", "port", 25565, "rconEnabled", true, "rconPort", 25575)));
        assertEquals(201, send("POST", serversOf(host), owner, minecraft).statusCode());
        for (String invalid : List.of(
                """
                {"name":"Invalid","gameType":"GENERIC","monitoringConfig":{"runtimeType":"DOCKER",
                "runtimeConfig":{"unitName":"abc.service"}}}
                """,
                """
                {"name":"Invalid","gameType":"MINECRAFT","monitoringConfig":{"runtimeType":"DOCKER",
                "runtimeConfig":{"containerName":"game-v4"},"gameConfig":{"address":"192.0.2.1","port":25565}}}
                """,
                """
                {"name":"Invalid","gameType":"GENERIC","monitoringConfig":{"intervalSeconds":61,"runtimeType":"DOCKER",
                "runtimeConfig":{"containerName":"game-v5"}}}
                """)) {
            problem(send("POST", serversOf(host), owner, JSON.readTree(invalid)), 400, "INVALID_REQUEST");
        }
    }

    @Test
    void concurrentSelectorCreationAllowsOneServer() throws Exception {
        String host = hostPath(owner);
        var results = race(() -> send("POST", serversOf(host), owner, docker("Unique")),
                () -> send("POST", serversOf(host), owner, docker(" Unique ")));
        assertEquals(List.of(201, 409), results.stream().map(HttpResponse::statusCode).sorted().toList());
        problem(results.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow(),
                409, "SELECTOR_ALREADY_EXISTS");
        assertEquals(1, json(send("GET", serversOf(host), owner, null)).path("items").size());
        assertEquals(201, send("POST", serversOf(host), owner, docker("unique")).statusCode());
    }

    @Test
    void concurrentHostDeletionAndServerCreationRespectForeignKey() throws Exception {
        String host = hostPath(owner);
        var pair = race(() -> send("DELETE", host, owner, null),
                () -> send("POST", serversOf(host), owner, docker("Race")));
        var deletion = pair.get(0);
        var creation = pair.get(1);
        if (creation.statusCode() == 201) {
            problem(deletion, 409, "HOST_NOT_EMPTY");
            assertEquals(1, json(send("GET", serversOf(host), owner, null)).path("items").size());
        } else {
            assertEquals(204, deletion.statusCode());
            problem(creation, 404, "RESOURCE_NOT_FOUND");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"agent", "monitoring_config"})
    void rollsBackAllThreeInsertsWhenDependencyFails(String table) throws Exception {
        String host = hostPath(owner);
        int agents = jdbc.queryForObject("select count(*) from agent", Integer.class);
        int configs = jdbc.queryForObject("select count(*) from monitoring_config", Integer.class);
        jdbc.execute("alter table " + table + " add constraint gp003_test_failure check (false) not valid");
        try {
            problem(send("POST", serversOf(host), owner, docker("Rollback")), 500, "INTERNAL_ERROR");
        } finally {
            jdbc.execute("alter table " + table + " drop constraint gp003_test_failure");
        }
        assertEquals(0, json(send("GET", serversOf(host), owner, null)).path("items").size());
        assertEquals(agents, jdbc.queryForObject("select count(*) from agent", Integer.class));
        assertEquals(configs, jdbc.queryForObject("select count(*) from monitoring_config", Integer.class));
    }

    private record Request(String method, String path, Object body) {
    }

    private String userToken() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into app_user values (?, ?, ?, ?, now())", id, id + "@example.test", "Fixture", "unused");
        return tokens.issue(id);
    }

    private HttpResponse<String> createHost(String token) throws Exception {
        var response = send("POST", HOSTS, token, Map.of("name", " Host ", "description", "Description"));
        assertEquals(201, response.statusCode());
        return response;
    }

    private String hostPath(String token) throws Exception {
        return HOSTS + "/" + json(createHost(token)).path("id").asString();
    }

    private static String serversOf(String host) {
        return host + "/game-servers";
    }

    private static Map<String, Object> docker(String selector) {
        return Map.of("name", "Game", "description", "Description", "gameType", "GENERIC", "monitoringConfig",
                Map.of("runtimeType", "DOCKER", "runtimeConfig", Map.of("containerName", selector)));
    }

    private static JsonNode json(HttpResponse<String> result) {
        return JSON.readTree(result.body());
    }

    private static void problem(HttpResponse<String> result, int status, String code) {
        assertEquals(status, result.statusCode());
        assertTrue(result.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        assertEquals(code, json(result).path("code").asString());
    }

    private HttpResponse<String> send(String method, String path, String token, Object body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        }
        try (var client = HttpClient.newHttpClient()) {
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        CountDownLatch gate = new CountDownLatch(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(() -> {
                gate.countDown();
                gate.await();
                return first.call();
            });
            var b = executor.submit(() -> {
                gate.countDown();
                gate.await();
                return second.call();
            });
            return List.of(a.get(), b.get());
        }
    }
}
