package com.gamepulse.agent.application;

import com.gamepulse.agent.domain.Agent;
import com.gamepulse.agent.domain.Agent.ConfigStatus;
import com.gamepulse.agent.domain.Agent.Status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static com.gamepulse.agent.application.AgentFailure.Reason.*;

public final class AgentLifecycle {
    public record Enrollment(UUID id, UUID agentId, Instant expiresAt) { }

    public record LockedAgent(Agent agent, byte[] credentialDigest) { }

    public record EnrollInput(String machineId, String agentVersion, String hostname, String os) { }

    public record Heartbeat(String agentVersion, Integer appliedConfigVersion, ConfigStatus configStatus) { }

    public record Issued(String enrollmentToken, Instant expiresAt) {
        @Override public String toString() { return "Issued[expiresAt=" + expiresAt + "]"; }
    }

    public record Connected(Agent agent, String agentToken) {
        @Override public String toString() { return "Connected[agentId=" + agent.id() + "]"; }
    }

    public interface Store {
        Optional<UUID> findEnrollmentServer(byte[] digest);
        Optional<UUID> findCredentialServer(byte[] digest);
        Optional<LockedAgent> lock(UUID serverId);
        Optional<Enrollment> lockPendingEnrollment(UUID agentId, byte[] digest);
        void invalidatePending(UUID agentId, Instant now);
        void insertEnrollment(UUID agentId, byte[] digest, Instant now, Instant expires);
        void consume(UUID enrollmentId, Instant now);
        void update(Agent agent, byte[] digest);
    }

    private static final Pattern MACHINE_ID = Pattern.compile("[0-9a-f]{64}");
    private final Store store;

    public AgentLifecycle(Store store) {
        this.store = store;
    }

    public UUID enrollmentServer(byte[] digest) {
        return store.findEnrollmentServer(digest).orElseThrow(() -> new AgentFailure(INVALID_ENROLLMENT_TOKEN));
    }

    public UUID credentialServer(byte[] digest) {
        return store.findCredentialServer(digest).orElseThrow(() -> new AgentFailure(INVALID_AGENT_TOKEN));
    }

    public LockedAgent lock(UUID serverId) {
        return store.lock(serverId).orElseThrow(() -> new IllegalStateException("Missing provisioned agent"));
    }

    public Issued issue(LockedAgent current, Instant now) {
        Agent agent = current.agent();
        if (current.credentialDigest() != null) {
            throw new AgentFailure(AGENT_ALREADY_CONNECTED);
        }
        store.invalidatePending(agent.id(), now);
        if (agent.status() == Status.REVOKED) {
            store.update(agent.withStatus(Status.PENDING), null);
        }
        String token = AgentTokens.generate();
        Instant expires = now.plusSeconds(900);
        store.insertEnrollment(agent.id(), AgentTokens.digest(token, INVALID_ENROLLMENT_TOKEN), now, expires);
        return new Issued(token, expires);
    }

    public void revoke(LockedAgent current, Instant now) {
        store.invalidatePending(current.agent().id(), now);
        store.update(current.agent().withStatus(Status.REVOKED), null);
    }

    public Enrollment authorizeEnrollment(LockedAgent current, byte[] digest, Instant now) {
        if (current.agent().status() != Status.PENDING || current.credentialDigest() != null) {
            throw new AgentFailure(INVALID_ENROLLMENT_TOKEN);
        }
        return store.lockPendingEnrollment(current.agent().id(), digest)
                .filter(record -> now.isBefore(record.expiresAt()))
                .orElseThrow(() -> new AgentFailure(INVALID_ENROLLMENT_TOKEN));
    }

    public void validate(EnrollInput input) {
        if (input.machineId() == null || !MACHINE_ID.matcher(input.machineId()).matches()) {
            throw new AgentFailure(INVALID_REQUEST);
        }
        checked(input.agentVersion(), 64);
        if (input.hostname() != null) {
            checked(input.hostname(), 255);
        }
        if (input.os() != null) {
            checked(input.os(), 128);
        }
    }

    public Connected connect(LockedAgent current, Enrollment enrollment, EnrollInput input, Instant now) {
        store.consume(enrollment.id(), now);
        String token = AgentTokens.generate();
        Agent connected = current.agent().connected(input.agentVersion(), now);
        store.update(connected, AgentTokens.digest(token, INVALID_AGENT_TOKEN));
        return new Connected(connected, token);
    }

    public void authenticate(LockedAgent current, byte[] digest) {
        if (current.credentialDigest() == null
                || !MessageDigest.isEqual(current.credentialDigest(), digest)
                || (current.agent().status() != Status.ONLINE && current.agent().status() != Status.OFFLINE)) {
            throw new AgentFailure(INVALID_AGENT_TOKEN);
        }
    }

    public void heartbeat(LockedAgent current, Heartbeat input, int desiredVersion, Instant now) {
        Agent agent = current.agent();
        if (input == null) {
            store.update(agent.seen(agent.agentVersion(), agent.appliedConfigVersion(), agent.configStatus(), now),
                    current.credentialDigest());
            return;
        }
        String version = checked(input.agentVersion(), 64);
        Integer applied = input.appliedConfigVersion();
        if (applied != null && (applied < 1 || applied > desiredVersion)) {
            throw new AgentFailure(INVALID_APPLIED_VERSION);
        }
        if ((input.configStatus() == ConfigStatus.APPLIED && applied == null)
                || (input.configStatus() == null && applied != null)) {
            throw new AgentFailure(INVALID_REQUEST);
        }
        store.update(agent.seen(version, applied, input.configStatus(), now), current.credentialDigest());
    }

    private static String checked(String input, int maximum) {
        if (input == null || input.isBlank() || input.indexOf(0) >= 0
                || input.codePointCount(0, input.length()) > maximum
                || !StandardCharsets.UTF_8.newEncoder().canEncode(input)) {
            throw new AgentFailure(INVALID_REQUEST);
        }
        return input;
    }
}
