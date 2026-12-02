package com.gamepulse.inventory.api;

import com.gamepulse.agent.application.AgentFailure;
import com.gamepulse.agent.application.AgentLifecycle.EnrollInput;
import com.gamepulse.agent.application.AgentLifecycle.Heartbeat;
import com.gamepulse.agent.application.AgentLifecycle.Issued;
import com.gamepulse.agent.application.AgentProvisioning.InitialSettings;
import com.gamepulse.agent.domain.Agent;
import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.inventory.domain.RuntimeSelection.Type;
import com.gamepulse.bootstrap.AgentOperations;
import com.gamepulse.bootstrap.AgentOperations.Configuration;
import com.gamepulse.bootstrap.AgentOperations.ConfigurationChange;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import static com.gamepulse.inventory.api.InventoryRequests.*;
import static com.gamepulse.inventory.application.InventoryFailure.Reason.INVALID_REQUEST;

@RestController
@RequestMapping("/api/v1")
class AgentController {
    private static final int MAX_BODY_BYTES = 16 * 1024;
    private final AgentOperations operations;
    private final AgentRequestLimit issuance;
    private final AgentRequestLimit enrollment;

    AgentController(AgentOperations operations, Clock clock) {
        this.operations = operations;
        issuance = new AgentRequestLimit(5, clock);
        enrollment = new AgentRequestLimit(10, clock);
    }

    @GetMapping("/game-servers/{id}/agent")
    AgentView view(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        Agent agent = operations.view(owner(jwt), uuid(id));
        return new AgentView(agent.id(), agent.status(), agent.agentVersion(), agent.registeredAt(), agent.lastSeenAt(),
                agent.appliedConfigVersion(), agent.configStatus());
    }

    @PostMapping("/game-servers/{id}/agent/enrollment-token")
    ResponseEntity<Issued> issue(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        UUID owner = owner(jwt);
        Issued issued = operations.issue(owner, uuid(id), agent -> rejectLimited(issuance.admit(owner + "/" + agent)));
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(issued);
    }

    @PostMapping("/game-servers/{id}/agent/revoke")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        operations.revoke(owner(jwt), uuid(id));
    }

    @GetMapping("/game-servers/{id}/config")
    ConfigView ownerConfig(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return config(operations.viewConfig(owner(jwt), uuid(id)));
    }

    @PutMapping(path = "/game-servers/{id}/config", consumes = MediaType.APPLICATION_JSON_VALUE)
    ConfigView update(@AuthenticationPrincipal Jwt jwt, @PathVariable String id, HttpServletRequest request)
            throws IOException {
        JsonNode node = body(request);
        return config(operations.updateConfig(owner(jwt), uuid(id), () -> {
            int expected = integer(node.get("expectedVersion"));
            if (expected < 1) {
                throw new InventoryFailure(INVALID_REQUEST);
            }
            return expected;
        }, () -> {
            fields(node, "expectedVersion", "intervalSeconds", "monitoringEnabled", "runtimeType",
                    "runtimeConfig", "gameConfig");
            JsonNode enabled = node.get("monitoringEnabled");
            if (enabled == null || !enabled.isBoolean()) {
                throw new InventoryFailure(INVALID_REQUEST);
            }
            return new ConfigurationChange(runtime(node),
                    new InitialSettings(integer(node.get("intervalSeconds")), minecraft(node.get("gameConfig"))),
                    enabled.booleanValue());
        }));
    }

    @PostMapping(path = "/agent/enroll", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<EnrollmentView> enroll(HttpServletRequest request) throws IOException {
        rejectLimited(enrollment.admit(request.getRemoteAddr()));
        JsonNode body = body(request);
        fields(body, "enrollmentToken", "machineId", "agentVersion", "hostname", "os");
        var result = operations.enroll(text(body, "enrollmentToken", true),
                new EnrollInput(text(body, "machineId", true), text(body, "agentVersion", true),
                        text(body, "hostname", false), text(body, "os", false)));
        var view = new EnrollmentView(result.connected().agent().id(), result.connected().agentToken(),
                config(result.config()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }

    @PostMapping(path = "/agent/control", consumes = MediaType.APPLICATION_JSON_VALUE)
    AgentOperations.Control control(HttpServletRequest request) throws IOException {
        String token = token(request);
        JsonNode body = body(request);
        fields(body, "agentVersion", "appliedConfigVersion", "configStatus");
        JsonNode applied = body.get("appliedConfigVersion");
        String status = text(body, "configStatus", false);
        return operations.control(token, new Heartbeat(text(body, "agentVersion", true),
                applied == null || applied.isNull() ? null : integer(applied),
                status == null ? null : enumValue(Agent.ConfigStatus.class, status)));
    }

    @GetMapping("/agent/config")
    ConfigView agentConfig(HttpServletRequest request) {
        return config(operations.agentConfig(token(request)));
    }

    @PostMapping(path = "/agent/metrics", consumes = MediaType.APPLICATION_JSON_VALUE)
    AgentOperations.MetricsAccepted metrics(HttpServletRequest request) throws IOException {
        String credential = token(request);
        return operations.metrics(credential, MetricsRequests.packet(body(request)));
    }

    private static UUID owner(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }

    private static String token(HttpServletRequest request) {
        String value = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (value == null || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new AgentFailure(AgentFailure.Reason.INVALID_AGENT_TOKEN);
        }
        return value.substring(7);
    }

    private static void rejectLimited(long wait) {
        if (wait > 0) {
            throw new RequestLimit(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED", wait);
        }
    }

    private static JsonNode body(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            throw new RequestLimit(HttpStatus.CONTENT_TOO_LARGE, "REQUEST_TOO_LARGE", 0);
        }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            throw new RequestLimit(HttpStatus.CONTENT_TOO_LARGE, "REQUEST_TOO_LARGE", 0);
        }
        try {
            JsonNode result = JsonMapper.shared().readTree(bytes);
            if (result == null || !result.isObject()) {
                throw new InventoryFailure(INVALID_REQUEST);
            }
            return result;
        } catch (JacksonException invalid) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
    }

    private static ConfigView config(Configuration value) {
        var config = value.config();
        var server = value.server();
        var runtime = server.runtime();
        var game = config.gameConfig();
        return new ConfigView(server.gameType().name(), config.version(), config.intervalSeconds(),
                config.monitoringEnabled(), runtime.type().name(),
                Map.of(runtime.type() == Type.DOCKER ? "containerName" : "unitName", runtime.selector()),
                game == null ? null : new InventoryViews.MinecraftView(game.address(), game.port(),
                        game.rconEnabled(), game.rconPort()), config.updatedAt());
    }

    record AgentView(UUID id, Agent.Status status, String agentVersion, Instant registeredAt, Instant lastSeenAt,
                     Integer appliedConfigVersion, Agent.ConfigStatus configStatus) { }

    record ConfigView(String gameType, int version, int intervalSeconds, boolean monitoringEnabled,
                      String runtimeType, Map<String, String> runtimeConfig, InventoryViews.MinecraftView gameConfig,
                      Instant updatedAt) { }

    record EnrollmentView(UUID agentId, String agentToken, ConfigView config) {
        @Override public String toString() { return "EnrollmentView[agentId=" + agentId + "]"; }
    }

    static final class RequestLimit extends RuntimeException {
        final HttpStatus status;
        final String code;
        final long delay;

        RequestLimit(HttpStatus status, String code, long delay) {
            super(code);
            this.status = status;
            this.code = code;
            this.delay = delay;
        }
    }
}
