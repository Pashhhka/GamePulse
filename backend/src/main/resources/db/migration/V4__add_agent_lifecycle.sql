ALTER TABLE agent DROP CONSTRAINT agent_status_check;
UPDATE agent SET status = 'REVOKED' WHERE status = 'DISABLED';
ALTER TABLE agent
    ADD CONSTRAINT agent_status_check CHECK (status IN ('PENDING', 'ONLINE', 'OFFLINE', 'REVOKED')),
    ADD COLUMN credential_digest BYTEA,
    ADD COLUMN registered_at TIMESTAMPTZ,
    ADD COLUMN last_seen_at TIMESTAMPTZ,
    ADD COLUMN agent_version VARCHAR(64),
    ADD COLUMN applied_config_version INTEGER CHECK (applied_config_version >= 1),
    ADD COLUMN config_status VARCHAR(16) CHECK (config_status IN ('APPLIED', 'FAILED')),
    ADD CONSTRAINT uk_agent_credential_digest UNIQUE (credential_digest),
    ADD CONSTRAINT ck_agent_digest_length CHECK (octet_length(credential_digest) = 32),
    ADD CONSTRAINT ck_agent_active_credential CHECK (
        (status IN ('ONLINE', 'OFFLINE') AND credential_digest IS NOT NULL
            AND registered_at IS NOT NULL AND last_seen_at IS NOT NULL AND agent_version IS NOT NULL)
        OR (status IN ('PENDING', 'REVOKED') AND credential_digest IS NULL)
    ),
    ADD CONSTRAINT ck_agent_config_applied CHECK (config_status <> 'APPLIED' OR applied_config_version IS NOT NULL);

ALTER TABLE host
    ADD COLUMN hostname VARCHAR(255),
    ADD COLUMN os VARCHAR(128),
    ADD CONSTRAINT ck_host_machine_id CHECK (machine_id COLLATE "C" ~ '^[0-9a-f]{64}$');

CREATE TABLE enrollment_token (
    id UUID PRIMARY KEY,
    agent_id UUID NOT NULL REFERENCES agent (id) ON DELETE CASCADE,
    digest BYTEA NOT NULL UNIQUE CHECK (octet_length(digest) = 32),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK (expires_at > issued_at),
    consumed_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CHECK (consumed_at IS NULL OR revoked_at IS NULL)
);
CREATE INDEX ix_enrollment_token_agent ON enrollment_token (agent_id);
CREATE UNIQUE INDEX uk_enrollment_token_pending ON enrollment_token (agent_id)
    WHERE consumed_at IS NULL AND revoked_at IS NULL;
