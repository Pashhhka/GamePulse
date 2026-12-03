package com.gamepulse;

import com.gamepulse.identity.application.IdentityService.Tokens;
import com.gamepulse.monitoring.domain.Metrics.Scope;
import com.gamepulse.monitoring.domain.Metrics.Type;
import com.gamepulse.monitoring.infrastructure.JdbcMetrics;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.address=127.0.0.1")
class AgentLifecycleIT {
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String MACHINE = "ab".repeat(32);
    private static final String OTHER_MACHINE = "cd".repeat(32);
    private static final String AGENT_API = "/agent";
    @Container
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:18.7-trixie");

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        String secret = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        registry.add("GAMEPULSE_JWT_SECRET", () -> secret);
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestTime {
        @Bean @Primary
        MutableClock clock() {
            return new MutableClock();
        }
    }

    static final class MutableClock extends Clock {
        private final AtomicReference<Instant> time = new AtomicReference<>(Instant.parse("2026-12-01T00:00:00Z"));
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return time.get(); }
        void advance(long seconds) { time.updateAndGet(previous -> previous.plusSeconds(seconds)); }
    }

    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JdbcMetrics metrics;
    @Autowired private Tokens tokens;
    @Autowired private MutableClock clock;
    private String owner;
    private String outsider;

    @BeforeEach
    void setup() {
        clock.advance(901);
        owner = user();
        outsider = user();
    }

    @Test
    void migratesLegacyDisabledStatusWithoutKeepingAlias() {
        String schema = "gp004_upgrade";
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).target("3").load().migrate();
        UUID id = UUID.randomUUID();
        jdbc.update("insert into gp004_upgrade.app_user values (?, 'fixture@example.test', 'Fixture', 'unused', now())", id);
        jdbc.update("insert into gp004_upgrade.host (id, owner_id, name, created_at) values (?, ?, 'Host', now())", id, id);
        jdbc.update("""
                insert into gp004_upgrade.game_server
                (id, host_id, name, game_type, runtime_type, normalized_selector, created_at)
                values (?, ?, 'Server', 'GENERIC', 'DOCKER', 'legacy', now())
                """, id, id);
        jdbc.update("insert into gp004_upgrade.agent values (?, ?, 'DISABLED')", id, id);
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).load().migrate();
        assertEquals("REVOKED", jdbc.queryForObject("select status from gp004_upgrade.agent where id = ?", String.class, id));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
                jdbc.update("update gp004_upgrade.agent set status='DISABLED' where id = ?", id));
    }

    @Test
    void migratesMonitoringAndPreservesFirstSampleUntilRetentionCutoff() throws Exception {
        String schema = "gp005_upgrade";
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).target("4").load().migrate();
        var migrated = Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).target("5").load().migrate();
        assertEquals(1, migrated.migrationsExecuted);

        UUID hostId = UUID.fromString(host().substring("/hosts/".length()));
        Instant now = clock.instant();
        Instant cutoff = now.minus(Duration.ofDays(7));
        Instant expired = cutoff.minusSeconds(1);
        assertTrue(metrics.append(Scope.HOST, hostId, Map.of(Type.CPU_USAGE, 10.0), null, expired, now, 1));
        assertTrue(metrics.append(Scope.HOST, hostId, Map.of(Type.CPU_USAGE, 20.0), null, cutoff, now, 1));
        assertFalse(metrics.append(Scope.HOST, hostId, Map.of(Type.CPU_USAGE, 90.0), null, cutoff, now, 1));
        assertEquals(1, metrics.deleteExpired(cutoff, 1));
        assertEquals(20.0, metrics.history(Scope.HOST, hostId, Type.CPU_USAGE, expired, now).getFirst().value());
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
                jdbc.update("insert into metric_series (metric_type) values ('CPU_USAGE')"));
    }

    @Test
    void enrollHeartbeatRevokeAndReconnectSameRecord() throws Exception {
        assertEquals(6, jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class));
        String server = server(host(), "mc-one");
        var pending = result(call("GET", server + "/agent", owner, null), 200);
        assertEquals("PENDING", pending.path("status").asString());
        problem(call("GET", server + "/agent", outsider, null), 404, "RESOURCE_NOT_FOUND");
        problem(call("POST", server + "/agent/enrollment-token", outsider, null), 404, "RESOURCE_NOT_FOUND");
        String first = issue(server);
        String current = issue(server);
        problem(enroll(first, MACHINE), 401, "INVALID_ENROLLMENT_TOKEN");
        var enrolled = enroll(current, MACHINE);
        assertEquals("no-store", enrolled.headers().firstValue("Cache-Control").orElseThrow());
        var connected = result(enrolled, 200);
        String credential = connected.path("agentToken").asString();
        assertEquals(pending.path("id"), connected.path("agentId"));
        assertEquals(32, Base64.getUrlDecoder().decode(credential).length);
        assertEquals(32, jdbc.queryForObject("select octet_length(credential_digest) from agent where id = ?",
                Integer.class, UUID.fromString(pending.path("id").asString())));
        problem(enroll(current, MACHINE), 401, "INVALID_ENROLLMENT_TOKEN");
        problem(call("POST", server + "/agent/enrollment-token", owner, null), 409, "AGENT_ALREADY_CONNECTED");
        problem(call("GET", AGENT_API + "/config", owner, null), 401, "INVALID_AGENT_TOKEN");
        problem(call("GET", server + "/agent", credential, null), 401, "UNAUTHORIZED");

        clock.advance(45);
        assertStatus(server, "ONLINE");
        clock.advance(1);
        assertStatus(server, "OFFLINE");
        assertEquals("OFFLINE", result(call("GET", server, owner, null), 200).path("agent").path("status").asString());
        result(control(credential, 1), 200);
        assertStatus(server, "ONLINE");
        assertEquals(204, call("POST", server + "/agent/revoke", owner, null).statusCode());
        assertEquals(204, call("POST", server + "/agent/revoke", owner, null).statusCode());
        assertStatus(server, "REVOKED");
        problem(control(credential, 1), 401, "INVALID_AGENT_TOKEN");
        String replacement = issue(server);
        assertStatus(server, "PENDING");
        var reconnected = result(enroll(replacement, MACHINE), 200);
        assertEquals(pending.path("id"), reconnected.path("agentId"));
        problem(call("GET", AGENT_API + "/config", credential, null), 401, "INVALID_AGENT_TOKEN");
        assertEquals(200, call("GET", AGENT_API + "/config", reconnected.path("agentToken").asString(), null).statusCode());
    }

    @Test
    void enrollmentExpiresAndRevocationInvalidatesUnconsumedTokens() throws Exception {
        String server = server(host(), "mc-one");
        String expiring = issue(server);
        clock.advance(900);
        problem(enroll(expiring, MACHINE), 401, "INVALID_ENROLLMENT_TOKEN");
        String pending = issue(server);
        assertEquals(204, call("POST", server + "/agent/revoke", owner, null).statusCode());
        problem(enroll(pending, MACHINE), 401, "INVALID_ENROLLMENT_TOKEN");
    }

    @Test
    void sameHostWorksAndWrongMachineLeavesEnrollmentUsable() throws Exception {
        String host = host();
        String first = server(host, "mc-one");
        assertEquals(200, enroll(issue(first), MACHINE).statusCode());
        String second = server(host, "mc-two");
        String token = issue(second);
        problem(enroll(token, OTHER_MACHINE), 409, "MACHINE_ID_MISMATCH");
        assertEquals(200, enroll(token, MACHINE).statusCode());
    }

    @Test
    void concurrentTokensAndMachineBindingRemainUnique() throws Exception {
        String first = server(host(), "mc-one");
        String firstToken = issue(first);
        var use = race(() -> enroll(firstToken, MACHINE), () -> enroll(firstToken, MACHINE));
        assertEquals(List.of(200, 401), statuses(use));
        String a = issue(server(host(), "mc-two"));
        String b = issue(server(host(), "mc-three"));
        var machines = race(() -> enroll(a, OTHER_MACHINE), () -> enroll(b, OTHER_MACHINE));
        assertEquals(List.of(200, 409), statuses(machines));
    }

    @Test
    void racingRevokeAndDeleteCannotRestoreAccess() throws Exception {
        String revocable = server(host(), "mc-one");
        String token = issue(revocable);
        var revoked = race(() -> enroll(token, MACHINE), () -> call("POST", revocable + "/agent/revoke", owner, null));
        assertEquals(204, revoked.get(1).statusCode());
        assertStatus(revocable, "REVOKED");
        if (revoked.getFirst().statusCode() == 200) {
            String credential = json(revoked.getFirst()).path("agentToken").asString();
            problem(control(credential, 1), 401, "INVALID_AGENT_TOKEN");
        } else {
            problem(revoked.getFirst(), 401, "INVALID_ENROLLMENT_TOKEN");
        }

        String deletable = server(host(), "mc-two");
        String deleteToken = issue(deletable);
        var deleted = race(() -> enroll(deleteToken, OTHER_MACHINE), () -> call("DELETE", deletable, owner, null));
        assertEquals(204, deleted.get(1).statusCode());
        if (deleted.getFirst().statusCode() == 200) {
            String credential = json(deleted.getFirst()).path("agentToken").asString();
            problem(control(credential, 1), 401, "INVALID_AGENT_TOKEN");
        } else {
            problem(deleted.getFirst(), 401, "INVALID_ENROLLMENT_TOKEN");
        }
        problem(enroll(deleteToken, OTHER_MACHINE), 401, "INVALID_ENROLLMENT_TOKEN");
    }

    @Test
    void compareAndSetConfigurationRollsBackSelectorConflictAndKeepsHeartbeatDuringPause() throws Exception {
        String host = host();
        String server = server(host, "mc-one");
        server(host, "mc-two");
        String credential = result(enroll(issue(server), MACHINE), 200).path("agentToken").asString();
        problem(call("PUT", server + "/config", outsider, update(1, "mc-one", true)), 404, "RESOURCE_NOT_FOUND");
        problem(call("PUT", server + "/config", owner, Map.of("expectedVersion", 2, "bad", true)),
                409, "CONFIG_VERSION_CONFLICT");
        assertEquals(1, result(call("PUT", server + "/config", owner, update(1, "mc-one", true)), 200)
                .path("version").asInt());
        problem(call("PUT", server + "/config", owner, update(1, "mc-two", false)), 409, "SELECTOR_ALREADY_EXISTS");
        var unchanged = result(call("GET", server + "/config", owner, null), 200);
        assertEquals(1, unchanged.path("version").asInt());
        assertTrue(unchanged.path("monitoringEnabled").asBoolean());
        assertEquals(2, result(call("PUT", server + "/config", owner, update(1, "mc-new", false)), 200)
                .path("version").asInt());
        clock.advance(1);
        var heartbeat = result(control(credential, 1), 200);
        assertFalse(heartbeat.path("monitoringEnabled").asBoolean());
        assertEquals(2, heartbeat.path("desiredConfigVersion").asInt());
        assertEquals("mc-new", result(call("GET", AGENT_API + "/config", credential, null), 200)
                .path("runtimeConfig").path("containerName").asString());
        result(call("POST", AGENT_API + "/control", credential,
                Map.of("agentVersion", "dev", "appliedConfigVersion", 1, "configStatus", "FAILED")), 200);
        var agent = result(call("GET", server + "/agent", owner, null), 200);
        assertEquals("ONLINE", agent.path("status").asString());
        assertEquals("FAILED", agent.path("configStatus").asString());
        assertEquals(1, agent.path("appliedConfigVersion").asInt());
    }

    @Test
    void enforcesIssuanceEnrollmentAndStreamingBodyLimits() throws Exception {
        String server = server(host(), "mc-one");
        for (int i = 0; i < 5; i++) {
            issue(server);
        }
        var response = call("POST", server + "/agent/enrollment-token", owner, null);
        problem(response, 429, "RATE_LIMIT_EXCEEDED");
        assertTrue(response.headers().firstValue("Retry-After").isPresent());
        byte[] oversized = "x".repeat(16385).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (var body : List.of(HttpRequest.BodyPublishers.ofByteArray(oversized),
                HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(oversized)))) {
            problem(send(request(AGENT_API + "/enroll", null).header("Content-Type", "application/json")
                    .POST(body).build()), 413, "REQUEST_TOO_LARGE");
        }
        for (int i = 0; i < 8; i++) {
            problem(enroll("bad", MACHINE), 401, "INVALID_ENROLLMENT_TOKEN");
        }
        problem(enroll("bad", MACHINE), 429, "RATE_LIMIT_EXCEEDED");
    }

    @Test
    void authenticatesAndValidatesMetricsWithoutUpdatingHeartbeat() throws Exception {
        String host = host();
        String server = server(host, "generic-one");
        String token = result(enroll(issue(server), MACHINE), 200).path("agentToken").asString();
        var seen = result(call("GET", server + "/agent", owner, null), 200).path("lastSeenAt").asString();
        clock.advance(5);
        var payload = packet(1, clock.instant(), 12.0);
        problem(sendMetrics(owner, payload), 401, "INVALID_AGENT_TOKEN");
        problem(sendMetrics(token, packet(1, clock.instant().minusSeconds(121), 12.0)), 400, "INVALID_REQUEST");
        problem(sendMetrics(token, packet(1, clock.instant().plusSeconds(31), 12.0)), 400, "INVALID_REQUEST");
        problem(sendMetrics(token, packet(1, clock.instant(), 100.1)), 400, "INVALID_REQUEST");
        problem(sendMetrics(token, packet(2, clock.instant(), 12.0)), 409, "CONFIG_VERSION_MISMATCH");
        result(sendMetrics(token, payload), 200);
        result(sendMetrics(token, packet(1, clock.instant(), 48.0)), 200);
        assertEquals(12.0, metrics.history(Scope.HOST, id(host), Type.CPU_USAGE,
                clock.instant(), clock.instant().plusSeconds(1)).getFirst().value());
        assertEquals(seen, result(call("GET", server + "/agent", owner, null), 200).path("lastSeenAt").asString());
        result(call("PUT", server + "/config", owner, update(1, "generic-one", false)), 200);
        problem(sendMetrics(token, payload), 409, "MONITORING_PAUSED");
        assertNull(metrics.source(id(host)).agentId());
    }

    @Test
    void electsOneSourceDuringRacesAndKeepsBothRuntimeSeries() throws Exception {
        String host = host();
        String a = server(host, "generic-one");
        String b = server(host, "generic-two");
        var first = result(enroll(issue(a), MACHINE), 200);
        var second = result(enroll(issue(b), MACHINE), 200);
        String aToken = first.path("agentToken").asString();
        String bToken = second.path("agentToken").asString();
        Instant initial = clock.instant();
        assertEquals(List.of(200, 200), statuses(race(
                () -> sendMetrics(aToken, packet(1, initial, 10.0)),
                () -> sendMetrics(bToken, packet(1, initial, 20.0)))));
        var winner = metrics.source(id(host)).agentId();
        assertEquals(1, metrics.history(Scope.HOST, id(host), Type.CPU_USAGE, initial, initial.plusSeconds(1)).size());
        for (String path : List.of(a, b)) {
            assertEquals(1, metrics.history(Scope.RUNTIME, id(path), Type.MEMORY_USED_BYTES,
                    initial, initial.plusSeconds(1)).size());
        }

        clock.advance(46);
        result(control(aToken, 1), 200);
        result(control(bToken, 1), 200);
        boolean aWon = winner.toString().equals(first.path("agentId").asString());
        String backupToken = aWon ? bToken : aToken;
        String formerToken = aWon ? aToken : bToken;
        assertEquals(List.of(200, 200), statuses(race(
                () -> sendMetrics(backupToken, packet(1, clock.instant(), 30.0)),
                () -> sendMetrics(backupToken, packet(1, clock.instant(), 30.0)))));
        result(sendMetrics(formerToken, packet(1, clock.instant().plusSeconds(1), 40.0)), 200);
        assertNotEquals(winner, metrics.source(id(host)).agentId());
        var history = metrics.history(Scope.HOST, id(host), Type.CPU_USAGE, initial, clock.instant().plusSeconds(2));
        assertEquals(2, history.size());
        assertEquals(30.0, history.getLast().value());
    }

    @Test
    void rollsBackHostSamplesAndSourceWhenRuntimeWriteFails() throws Exception {
        String host = host();
        String server = server(host, "generic-rollback");
        String token = result(enroll(issue(server), MACHINE), 200).path("agentToken").asString();
        var packet = new java.util.HashMap<>(packet(1, clock.instant(), 19.0));
        packet.put("runtimeMetrics", Map.of("memoryUsedBytes", 987654321));
        jdbc.execute("ALTER TABLE metric_sample ADD CONSTRAINT test_runtime_failure CHECK (value <> 987654321)");
        try {
            assertEquals(500, sendMetrics(token, packet).statusCode());
            assertNull(metrics.source(id(host)));
            assertTrue(metrics.history(Scope.HOST, id(host), Type.CPU_USAGE,
                    clock.instant(), clock.instant().plusSeconds(1)).isEmpty());
        } finally {
            jdbc.execute("ALTER TABLE metric_sample DROP CONSTRAINT test_runtime_failure");
        }
    }

    @Test
    void serializesIngestionWithPauseSelectorChangeRevokeAndDeletion() throws Exception {
        String host = host();
        String server = server(host, "generic-state");
        String token = result(enroll(issue(server), MACHINE), 200).path("agentToken").asString();
        var initial = packet(1, clock.instant(), 13.0);
        var pause = race(() -> sendMetrics(token, initial),
                () -> call("PUT", server + "/config", owner, update(1, "generic-state", false)));
        assertTrue(List.of(200, 409).contains(pause.getFirst().statusCode()));
        assertEquals(200, pause.getLast().statusCode());
        var source = metrics.source(id(host));
        assertTrue(source == null || source.agentId() == null);

        result(call("PUT", server + "/config", owner, update(2, "generic-state", true)), 200);
        clock.advance(5);
        result(sendMetrics(token, packet(3, clock.instant(), 25.0)), 200);
        clock.advance(5);
        var selector = race(() -> sendMetrics(token, packet(3, clock.instant(), 26.0)),
                () -> call("PUT", server + "/config", owner, update(3, "generic-replaced", true)));
        assertTrue(List.of(200, 409).contains(selector.getFirst().statusCode()));
        assertEquals(200, selector.getLast().statusCode());
        assertNull(metrics.source(id(host)).agentId());

        clock.advance(5);
        var revoke = race(() -> sendMetrics(token, packet(4, clock.instant(), 27.0)),
                () -> call("POST", server + "/agent/revoke", owner, null));
        assertTrue(List.of(200, 401).contains(revoke.getFirst().statusCode()));
        assertEquals(204, revoke.getLast().statusCode());
        assertNull(metrics.source(id(host)).agentId());

        String replacement = result(enroll(issue(server), MACHINE), 200).path("agentToken").asString();
        clock.advance(5);
        var deletion = race(() -> sendMetrics(replacement, packet(4, clock.instant(), 28.0)),
                () -> call("DELETE", server, owner, null));
        assertTrue(List.of(200, 401).contains(deletion.getFirst().statusCode()));
        assertEquals(204, deletion.getLast().statusCode());
        assertNull(metrics.source(id(host)).agentId());
        assertFalse(metrics.history(Scope.HOST, id(host), Type.CPU_USAGE,
                clock.instant().minusSeconds(30), clock.instant().plusSeconds(1)).isEmpty());
        assertTrue(metrics.history(Scope.RUNTIME, id(server), Type.MEMORY_USED_BYTES,
                clock.instant().minusSeconds(30), clock.instant().plusSeconds(1)).isEmpty());
    }

    @Test
    void returnsOwnedCurrentAndBoundedHistoryWithActiveSource() throws Exception {
        String host = host();
        String a = server(host, "current-one");
        String b = server(host, "current-two");
        var first = result(enroll(issue(a), MACHINE), 200);
        var second = result(enroll(issue(b), MACHINE), 200);
        String aToken = first.path("agentToken").asString();
        String bToken = second.path("agentToken").asString();
        String current = host + "/metrics/current";
        assertTrue(result(call("GET", current, owner, null), 200).path("activeSourceAgentId").isNull());
        assertEquals(401, call("GET", current, aToken, null).statusCode());
        problem(call("GET", current, outsider, null), 404, "RESOURCE_NOT_FOUND");
        Instant initial = clock.instant();
        result(sendMetrics(aToken, packet(1, initial, 0.0)), 200);
        var initialView = result(call("GET", current, owner, null), 200);
        assertEquals(first.path("agentId").asString(), initialView.path("activeSourceAgentId").asString());
        assertEquals(0.0, initialView.path("metrics").get(0).path("value").asDouble());
        assertTrue(initialView.path("metrics").get(1).path("value").isNull());

        clock.advance(5);
        var stop = new java.util.HashMap<>(packet(1, clock.instant(), 9.0));
        stop.put("runtimeStatus", "STOPPED");
        stop.remove("runtimeMetrics");
        result(sendMetrics(aToken, stop), 200);
        var stopped = result(call("GET", a + "/metrics/current", owner, null), 200);
        assertEquals("STOPPED", stopped.path("runtimeStatus").asString());
        assertTrue(stopped.path("metrics").get(1).path("value").isNull());
        var path = host + "/metrics/history?metricType=CPU_USAGE&from=" + initial + "&to=" + clock.instant();
        assertEquals(1, result(call("GET", path, owner, null), 200).path("points").size());
        problem(call("GET", path, outsider, null), 404, "RESOURCE_NOT_FOUND");
        problem(call("GET", host + "/metrics/history?metricType=CPU_USAGE&from="
                + initial.minus(Duration.ofDays(7)) + "&to=" + clock.instant(), owner, null), 400, "INVALID_REQUEST");
        problem(call("GET", b + "/metrics/history?metricType=DISK_USED_BYTES&from="
                + initial + "&to=" + clock.instant(), owner, null), 400, "INVALID_REQUEST");

        result(call("PUT", a + "/config", owner, update(1, "current-one", false)), 200);
        assertTrue(result(call("GET", current, owner, null), 200).path("activeSourceAgentId").isNull());
        result(sendMetrics(bToken, packet(1, clock.instant().plusSeconds(1), 21.0)), 200);
        assertEquals(second.path("agentId").asString(),
                result(call("GET", current, owner, null), 200).path("activeSourceAgentId").asString());
        assertEquals("RUNNING", result(call("GET", b + "/metrics/current", owner, null), 200).path("runtimeStatus").asString());
    }

    @Test
    void acceptsSystemdMetricsAndUsesExistingStateAndConfigRules() throws Exception {
        String host = host();
        String selector = "gamepulse@survival.service";
        var runtime = Map.of("unitName", selector);
        String server = "/game-servers/" + result(call("POST", host + "/game-servers", owner,
                Map.of("name", "Systemd fixture", "gameType", "GENERIC", "monitoringConfig",
                        Map.of("runtimeType", "SYSTEMD", "runtimeConfig", runtime))), 201).path("id").asString();
        var enrolled = result(enroll(issue(server), MACHINE), 200);
        String token = enrolled.path("agentToken").asString();
        var config = result(call("GET", AGENT_API + "/config", token, null), 200);
        assertEquals("SYSTEMD", config.path("runtimeType").asString());
        assertEquals(selector, config.path("runtimeConfig").path("unitName").asString());
        var before = result(call("GET", server + "/agent", owner, null), 200).path("lastSeenAt");

        Instant initial = clock.instant().plusSeconds(1);
        clock.advance(1);
        var running = new java.util.HashMap<>(packet(1, initial, 12.5));
        running.put("runtimeMetrics", Map.of("cpuUsage", 1.25, "memoryUsedBytes", 8192));
        result(sendMetrics(token, running), 200);
        assertEquals(before, result(call("GET", server + "/agent", owner, null), 200).path("lastSeenAt"));
        var current = result(call("GET", server + "/metrics/current", owner, null), 200);
        assertEquals("RUNNING", current.path("runtimeStatus").asString());
        assertEquals("NOT_APPLICABLE", current.path("gameInterfaceStatus").asString());
        assertEquals(1.25, current.path("metrics").get(0).path("value").asDouble());
        assertEquals(8192, current.path("metrics").get(1).path("value").asInt());
        assertEquals(enrolled.path("agentId"), result(call("GET", host + "/metrics/current", owner, null), 200)
                .path("activeSourceAgentId"));

        clock.advance(5);
        result(sendMetrics(token, Map.of("configVersion", 1, "collectedAt", clock.instant().toString(),
                "runtimeStatus", "STOPPED", "gameInterfaceStatus", "NOT_APPLICABLE")), 200);
        var stopped = result(call("GET", server + "/metrics/current", owner, null), 200);
        assertEquals("STOPPED", stopped.path("runtimeStatus").asString());
        assertTrue(stopped.path("metrics").get(0).path("value").isNull());
        assertTrue(stopped.path("metrics").get(1).path("value").isNull());
        assertStatus(server, "ONLINE");
        var history = result(call("GET", server + "/metrics/history?metricType=MEMORY_USED_BYTES&from="
                + initial + "&to=" + clock.instant(), owner, null), 200);
        assertEquals(1, history.path("points").size());
        assertEquals(8192, history.path("points").get(0).path("value").asInt());

        result(call("PUT", server + "/config", owner, Map.of("expectedVersion", 1, "intervalSeconds", 15,
                "monitoringEnabled", false, "runtimeType", "SYSTEMD", "runtimeConfig", runtime)), 200);
        problem(sendMetrics(token, running), 409, "MONITORING_PAUSED");
        result(control(token, 2), 200);
        result(call("PUT", server + "/config", owner, Map.of("expectedVersion", 2, "intervalSeconds", 15,
                "monitoringEnabled", true, "runtimeType", "SYSTEMD", "runtimeConfig", runtime)), 200);
        problem(sendMetrics(token, running), 409, "CONFIG_VERSION_MISMATCH");
        clock.advance(5);
        result(sendMetrics(token, packet(3, clock.instant(), 20)), 200);
        assertEquals("RUNNING", result(call("GET", server + "/metrics/current", owner, null), 200)
                .path("runtimeStatus").asString());
    }

    @Test
    void migratesLegacyMinecraftConfiguration() {
        String schema = "gp007_upgrade";
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).target("5").load().migrate();
        UUID id = UUID.randomUUID();
        jdbc.update("insert into gp007_upgrade.app_user values (?, 'legacy@example.test', 'Fixture', 'unused', now())", id);
        jdbc.update("insert into gp007_upgrade.host (id, owner_id, name, created_at) values (?, ?, 'Host', now())", id, id);
        jdbc.update("""
                insert into gp007_upgrade.game_server
                (id, host_id, name, game_type, runtime_type, normalized_selector, created_at)
                values (?, ?, 'Paper', 'MINECRAFT', 'DOCKER', 'paper', now())
                """, id, id);
        jdbc.update("""
                insert into gp007_upgrade.monitoring_config
                (game_server_id, version, interval_seconds, monitoring_enabled, game_address, game_port,
                 rcon_enabled, rcon_port, updated_at)
                values (?, 2, 5, true, '::1', 25565, true, 25575, now())
                """, id);
        assertEquals(1, Flyway.configure().dataSource(jdbc.getDataSource()).schemas(schema).load()
                .migrate().migrationsExecuted);
        assertEquals(Map.of("game_address", "::1", "game_port", 25565, "rcon_enabled", true, "rcon_port", 25575),
                jdbc.queryForMap("select game_address, game_port, rcon_enabled, rcon_port "
                        + "from gp007_upgrade.monitoring_config where game_server_id = ?", id));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into gp007_upgrade.metric_series (host_id, metric_type) values (?, 'PLAYERS_ONLINE')", id));
    }

    @Test
    void keepsMinecraftObservationsIndependentAndPreservesHistory() throws Exception {
        String host = host();
        var game = Map.of("address", "127.0.0.1", "port", 25565);
        String server = "/game-servers/" + result(call("POST", host + "/game-servers", owner, Map.of(
                "name", "Paper", "gameType", "MINECRAFT", "monitoringConfig", Map.of(
                        "runtimeType", "DOCKER", "runtimeConfig", Map.of("containerName", "paper"),
                        "gameConfig", game))), 201).path("id").asString();
        String token = result(enroll(issue(server), MACHINE), 200).path("agentToken").asString();
        assertEquals(game.size(), result(call("GET", AGENT_API + "/config", token, null), 200).path("gameConfig").size());
        String current = server + "/metrics/current";
        Instant start = clock.instant();
        var first = new java.util.HashMap<>(packet(1, start, 12));
        first.put("runtimeStatus", "UNKNOWN");
        first.put("gameInterfaceStatus", "AVAILABLE");
        first.put("gameMetrics", Map.of("playersOnline", 0, "playersMax", 5));
        result(sendMetrics(token, first), 200);
        var values = result(call("GET", current, owner, null), 200);
        assertEquals("UNKNOWN", values.path("runtimeStatus").asString());
        assertEquals("AVAILABLE", values.path("gameInterfaceStatus").asString());
        assertEquals(0, metricValue(values, "PLAYERS_ONLINE").asInt());
        assertEquals(5, metricValue(values, "PLAYERS_MAX").asInt());

        clock.advance(1);
        var second = new java.util.HashMap<>(packet(1, clock.instant(), 13));
        second.put("gameInterfaceStatus", "AVAILABLE");
        second.put("gameMetrics", Map.of("playersOnline", 1));
        result(sendMetrics(token, second), 200);
        values = result(call("GET", current, owner, null), 200);
        assertEquals(1, metricValue(values, "PLAYERS_ONLINE").asInt());
        assertTrue(metricValue(values, "PLAYERS_MAX").isNull());

        clock.advance(1);
        var unavailable = new java.util.HashMap<>(packet(1, clock.instant(), 14));
        unavailable.put("gameInterfaceStatus", "UNAVAILABLE");
        unavailable.put("gameMetrics", Map.of("playersOnline", 0));
        problem(sendMetrics(token, unavailable), 400, "INVALID_REQUEST");
        unavailable.remove("gameMetrics");
        result(sendMetrics(token, unavailable), 200);
        values = result(call("GET", current, owner, null), 200);
        assertEquals("RUNNING", values.path("runtimeStatus").asString());
        assertEquals("UNAVAILABLE", values.path("gameInterfaceStatus").asString());
        assertEquals(1024, metricValue(values, "MEMORY_USED_BYTES").asInt());
        assertTrue(metricValue(values, "PLAYERS_ONLINE").isNull());
        var history = result(call("GET", server + "/metrics/history?metricType=PLAYERS_ONLINE&from="
                + start + "&to=" + clock.instant(), owner, null), 200).path("points");
        assertEquals(2, history.size());
        assertEquals(0, history.get(0).path("value").asInt());
        assertEquals(1, history.get(1).path("value").asInt());

        var changed = new java.util.HashMap<>(update(1, "paper", true));
        changed.put("gameConfig", Map.of("address", "::1", "port", 25565));
        result(call("PUT", server + "/config", owner, changed), 200);
        values = result(call("GET", current, owner, null), 200);
        assertEquals("UNKNOWN", values.path("gameInterfaceStatus").asString());
        assertTrue(metricValue(values, "PLAYERS_ONLINE").isNull());
        problem(sendMetrics(token, first), 409, "CONFIG_VERSION_MISMATCH");
    }

    private static JsonNode metricValue(JsonNode current, String type) {
        for (var metric : current.path("metrics")) {
            if (type.equals(metric.path("metricType").asString())) {
                return metric.path("value");
            }
        }
        throw new AssertionError("Missing metric " + type);
    }

    private static UUID id(String path) {
        return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
    }

    private static Map<String, Object> packet(int version, Instant at, double cpu) {
        return Map.of("configVersion", version, "collectedAt", at.toString(), "runtimeStatus", "RUNNING",
                "gameInterfaceStatus", "NOT_APPLICABLE", "hostMetrics", Map.of("cpuUsage", cpu),
                "runtimeMetrics", Map.of("memoryUsedBytes", 1024));
    }

    private HttpResponse<String> sendMetrics(String token, Object payload) throws Exception {
        return call("POST", AGENT_API + "/metrics", token, payload);
    }

    private Map<String, Object> update(int version, String name, boolean enabled) {
        return Map.of("expectedVersion", version, "intervalSeconds", 15, "monitoringEnabled", enabled,
                "runtimeType", "DOCKER", "runtimeConfig", Map.of("containerName", name));
    }

    private void assertStatus(String server, String status) throws Exception {
        assertEquals(status, result(call("GET", server + "/agent", owner, null), 200).path("status").asString());
    }

    private HttpResponse<String> enroll(String token, String machine) throws Exception {
        return call("POST", AGENT_API + "/enroll", null,
                Map.of("enrollmentToken", token, "machineId", machine, "agentVersion", "dev"));
    }

    private HttpResponse<String> control(String token, int applied) throws Exception {
        return call("POST", AGENT_API + "/control", token,
                Map.of("agentVersion", "dev", "appliedConfigVersion", applied, "configStatus", "APPLIED"));
    }

    private String issue(String server) throws Exception {
        var response = call("POST", server + "/agent/enrollment-token", owner, null);
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        return result(response, 201).path("enrollmentToken").asString();
    }

    private String user() {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into app_user values (?, ?, ?, ?, now())", id, id + "@example.test", "Fixture", "unused");
        return tokens.issue(id);
    }

    private String host() throws Exception {
        return "/hosts/" + result(call("POST", "/hosts", owner, Map.of("name", "Host")), 201).path("id").asString();
    }

    private String server(String host, String selector) throws Exception {
        return "/game-servers/" + result(call("POST", host + "/game-servers", owner,
                Map.of("name", "Server", "gameType", "GENERIC", "monitoringConfig",
                        Map.of("runtimeType", "DOCKER", "runtimeConfig", Map.of("containerName", selector)))), 201)
                .path("id").asString();
    }

    private HttpRequest.Builder request(String path, String token) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1" + path))
                .timeout(Duration.ofSeconds(15));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return request;
    }

    private HttpResponse<String> call(String method, String path, String token, Object input) throws Exception {
        var request = request(path, token);
        if (input == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(input)));
        }
        return send(request.build());
    }

    private static HttpResponse<String> send(HttpRequest request) throws Exception {
        try (var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }

    private static JsonNode result(HttpResponse<String> response, int status) {
        assertEquals(status, response.statusCode());
        return json(response);
    }

    private static void problem(HttpResponse<String> response, int status, String code) {
        assertEquals(code, result(response, status).path("code").asString());
    }

    private static List<Integer> statuses(List<HttpResponse<String>> responses) {
        return responses.stream().map(HttpResponse::statusCode).sorted().toList();
    }

    private static <T> List<T> race(Callable<T> first, Callable<T> second) throws Exception {
        CountDownLatch gate = new CountDownLatch(2);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(() -> { gate.countDown(); gate.await(); return first.call(); });
            var b = executor.submit(() -> { gate.countDown(); gate.await(); return second.call(); });
            return List.of(a.get(), b.get());
        }
    }
}
