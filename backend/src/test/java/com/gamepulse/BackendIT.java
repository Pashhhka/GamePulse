package com.gamepulse;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.io.ByteArrayInputStream;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import tools.jackson.databind.JsonNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "server.address=127.0.0.1"
})
class BackendIT {
    private static final byte[] SIGNING_KEY = new SecureRandom().generateSeed(64);
    private static final String AUTH = "/api/v1/auth";
    private static final String PASSWORD = "  sample test password  ";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7-trixie");

    @DynamicPropertySource
    static void configureDatabase(DynamicPropertyRegistry registry) {
        String encoded = Base64.getEncoder().encodeToString(SIGNING_KEY);
        registry.add("GAMEPULSE_JWT_SECRET", () -> encoded);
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
    void appliesUserMigrationOnce() {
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

    @Test
    void authenticatesTwoIndependentProfilesAndLimitsLoginRequests() throws Exception {
        String first = "first@example.test";
        String second = "second@example.test";
        JsonNode created = profile(register("  First  ", "  FIRST@EXAMPLE.TEST  "), 201);
        assertEquals("First", created.path("name").asString());
        assertEquals(first, created.path("email").asString());
        String storedHash = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE email = ?", String.class, first);
        assertTrue(storedHash != null && storedHash.startsWith("$2a$12$") && storedHash.length() == 60);
        JsonNode other = profile(register("Second", second), 201);
        assertProblem(register("Duplicate", first), 409, "EMAIL_ALREADY_EXISTS");

        var wrong = login(first, PASSWORD.strip(), null);
        var unknown = login("missing@example.test", PASSWORD, null);
        assertProblem(wrong, 401, "INVALID_CREDENTIALS");
        assertProblem(unknown, 401, "INVALID_CREDENTIALS");
        assertEquals(json(wrong), json(unknown));

        String firstToken = accessToken(login(" FIRST@EXAMPLE.TEST ", PASSWORD, null), created.path("id").asString());
        String secondToken = accessToken(login(second, PASSWORD, null), other.path("id").asString());
        assertEquals(created, profile(getProfile(firstToken), 200));
        assertEquals(other, profile(getProfile(secondToken), 200));
        assertProblem(getProfile(null), 401, "UNAUTHORIZED");

        for (int attempt = 1; attempt <= 6; attempt++) {
            assertProblem(login(first, PASSWORD.strip(), "192.0.2." + attempt), 401, "INVALID_CREDENTIALS");
        }
        var limited = login(first, PASSWORD, "192.0.2.100");
        assertProblem(limited, 429, "RATE_LIMIT_EXCEEDED");
        long retry = Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow());
        assertTrue(retry > 0 && retry <= 60);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void mapsConcurrentRegistrationToOneCreationAndOneEmailConflict(CapturedOutput output) throws Exception {
        String email = "race@example.test";
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> register("First", email));
            var second = executor.submit(() -> register("Second", email));
            var responses = List.of(first.get(), second.get());
            assertEquals(List.of(201, 409), responses.stream().map(HttpResponse::statusCode).sorted().toList());
            assertProblem(responses.stream().filter(response -> response.statusCode() == 409).findFirst().orElseThrow(),
                    409, "EMAIL_ALREADY_EXISTS");
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM app_user WHERE email = ?", Integer.class, email));
        assertFalse(output.getAll().contains(email));
        assertTrue(output.getAll().contains("23505"));
        assertTrue(output.getAll().contains("uk_app_user_email"));
    }

    @Test
    void rejectsOversizedFixedAndChunkedBodiesAndMalformedJson() throws Exception {
        String oversized = "x".repeat(8193);
        var fixed = HttpRequest.BodyPublishers.ofString(oversized);
        var chunked = HttpRequest.BodyPublishers.ofInputStream(
                () -> new ByteArrayInputStream(oversized.getBytes(StandardCharsets.UTF_8)));
        for (var body : List.of(fixed, chunked)) {
            var request = request(AUTH + "/register").header("Content-Type", "application/json").POST(body).build();
            assertProblem(send(request), 413, "REQUEST_TOO_LARGE");
        }
        assertProblem(send(request(AUTH + "/register").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{" + " ".repeat(8191))).build()), 400, "INVALID_REQUEST");
    }

    enum InvalidToken { EXPIRED, ISSUER, AUDIENCE, ALGORITHM, SIGNATURE, MISSING_IAT, FUTURE_IAT, MISSING_EXP, BAD_SUB }

    @ParameterizedTest
    @EnumSource(InvalidToken.class)
    void rejectsInvalidTokens(InvalidToken invalid) throws Exception {
        Instant now = Instant.now();
        Instant issued = invalid == InvalidToken.EXPIRED ? now.minusSeconds(3601) : now.minusSeconds(10);
        if (invalid == InvalidToken.FUTURE_IAT) {
            issued = now.plusSeconds(60);
        }
        // Use an existing subject so a decoder accepting an invalid token would return 200.
        UUID user = UUID.randomUUID();
        jdbc.update("INSERT INTO app_user VALUES (?, ?, ?, ?, now())",
                user, user + "@example.test", "JWT test", "unused");
        var claims = new JWTClaimsSet.Builder()
                .issuer(invalid == InvalidToken.ISSUER ? "another-issuer" : "gamepulse")
                .audience(invalid == InvalidToken.AUDIENCE ? "another-api" : "gamepulse-api")
                .subject(invalid == InvalidToken.BAD_SUB ? "not-a-uuid" : user.toString());
        if (invalid != InvalidToken.MISSING_IAT) {
            claims.issueTime(Date.from(issued));
        }
        if (invalid != InvalidToken.MISSING_EXP) {
            claims.expirationTime(Date.from(issued.plusSeconds(3600)));
        }
        var token = new SignedJWT(new JWSHeader(invalid == InvalidToken.ALGORITHM
                ? JWSAlgorithm.HS384 : JWSAlgorithm.HS256), claims.build());
        token.sign(new MACSigner(invalid == InvalidToken.SIGNATURE
                ? new SecureRandom().generateSeed(64) : SIGNING_KEY));
        var result = getProfile(token.serialize());
        assertProblem(result, 401, "UNAUTHORIZED");
        assertEquals("Bearer", result.headers().firstValue("WWW-Authenticate").orElseThrow());
    }

    private static String accessToken(HttpResponse<String> response, String userId) throws Exception {
        assertEquals(200, response.statusCode());
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        JsonNode json = json(response);
        assertFalse(json.has("passwordHash"));
        assertEquals("Bearer", json.path("tokenType").asString());
        assertEquals(3600, json.path("expiresIn").asInt());
        String token = json.path("accessToken").asString();
        var claims = SignedJWT.parse(token).getJWTClaimsSet();
        assertEquals(Set.of("iss", "aud", "sub", "iat", "exp"), claims.getClaims().keySet());
        assertEquals(userId, claims.getSubject());
        return token;
    }

    private static JsonNode profile(HttpResponse<String> response, int status) throws Exception {
        assertEquals(status, response.statusCode());
        JsonNode json = json(response);
        assertFalse(json.has("passwordHash"));
        assertFalse(json.has("accessToken"));
        Instant.parse(json.path("createdAt").asString());
        return json;
    }

    private static void assertProblem(HttpResponse<String> response, int status, String code) throws Exception {
        assertEquals(status, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElseThrow().startsWith("application/problem+json"));
        JsonNode json = json(response);
        assertEquals(code, json.path("code").asString());
        assertEquals(status, json.path("status").asInt());
        assertFalse(json.has("passwordHash"));
    }

    private static JsonNode json(HttpResponse<String> response) throws Exception {
        return JsonMapper.shared().readTree(response.body());
    }

    private HttpResponse<String> register(String name, String email) throws Exception {
        return post("/register", java.util.Map.of("name", name, "email", email, "password", PASSWORD), null);
    }

    private HttpResponse<String> login(String email, String password, String forwarded) throws Exception {
        return post("/login", java.util.Map.of("email", email, "password", password), forwarded);
    }

    private HttpResponse<String> post(String path, Object body, String forwarded) throws Exception {
        var builder = request(AUTH + path).header("Content-Type", "application/json");
        if (forwarded != null) {
            builder.header("X-Forwarded-For", forwarded);
        }
        return send(builder.POST(HttpRequest.BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(body))).build());
    }

    private HttpResponse<String> getProfile(String token) throws Exception {
        var builder = request(AUTH + "/me");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return send(builder.build());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(15));
    }

    private HttpResponse<String> get(String path, String accept) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Accept", accept)
                .timeout(Duration.ofSeconds(10))
                .build();
        return send(request);
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }
}
