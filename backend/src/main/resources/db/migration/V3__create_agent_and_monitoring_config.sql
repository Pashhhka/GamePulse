CREATE TABLE agent (
    id UUID PRIMARY KEY,
    game_server_id UUID NOT NULL REFERENCES game_server (id) ON DELETE CASCADE,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'ONLINE', 'OFFLINE', 'DISABLED')),
    CONSTRAINT uk_agent_game_server UNIQUE (game_server_id)
);

CREATE TABLE monitoring_config (
    game_server_id UUID PRIMARY KEY REFERENCES game_server (id) ON DELETE CASCADE,
    version INTEGER NOT NULL CHECK (version >= 1),
    interval_seconds INTEGER NOT NULL CHECK (interval_seconds BETWEEN 5 AND 60),
    monitoring_enabled BOOLEAN NOT NULL,
    game_address VARCHAR(9),
    game_port INTEGER,
    rcon_enabled BOOLEAN,
    rcon_port INTEGER,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_monitoring_config_game CHECK (
        (game_address IS NULL AND game_port IS NULL AND rcon_enabled IS NULL AND rcon_port IS NULL)
        OR (game_address IS NOT NULL AND game_address IN ('127.0.0.1', '::1')
            AND game_port IS NOT NULL AND game_port BETWEEN 1 AND 65535
            AND rcon_enabled IS NOT NULL
            AND ((NOT rcon_enabled AND rcon_port IS NULL)
                OR (rcon_enabled AND rcon_port IS NOT NULL AND rcon_port BETWEEN 1 AND 65535)))
    )
);
