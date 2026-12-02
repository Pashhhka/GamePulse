package com.gamepulse.agent.application;

public final class AgentFailure extends RuntimeException {
    public enum Reason {
        INVALID_REQUEST, INVALID_ENROLLMENT_TOKEN, INVALID_AGENT_TOKEN, AGENT_ALREADY_CONNECTED,
        MACHINE_ID_MISMATCH, CONFIG_VERSION_CONFLICT, INVALID_APPLIED_VERSION,
        CONFIG_VERSION_MISMATCH, MONITORING_PAUSED
    }

    private final Reason reason;

    public AgentFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
