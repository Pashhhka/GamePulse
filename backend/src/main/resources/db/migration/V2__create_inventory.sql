CREATE TABLE host (
    id UUID PRIMARY KEY,
    owner_id UUID NOT NULL REFERENCES app_user (id),
    name VARCHAR(100) NOT NULL CHECK (char_length(name) >= 1),
    description VARCHAR(1000),
    machine_id TEXT,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_host_owner_created ON host (owner_id, created_at DESC, id DESC);
CREATE UNIQUE INDEX uk_host_owner_machine_id ON host (owner_id, machine_id) WHERE machine_id IS NOT NULL;

CREATE TABLE game_server (
    id UUID PRIMARY KEY,
    host_id UUID NOT NULL,
    name VARCHAR(100) NOT NULL CHECK (char_length(name) >= 1),
    description VARCHAR(1000),
    game_type VARCHAR(16) NOT NULL CHECK (game_type IN ('GENERIC', 'MINECRAFT')),
    runtime_type VARCHAR(16) NOT NULL,
    normalized_selector VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_game_server_host FOREIGN KEY (host_id) REFERENCES host (id) ON DELETE RESTRICT,
    CONSTRAINT uk_game_server_host_selector UNIQUE (host_id, runtime_type, normalized_selector),
    CONSTRAINT ck_game_server_selector CHECK (
        (runtime_type = 'DOCKER' AND char_length(normalized_selector) BETWEEN 2 AND 255
            AND normalized_selector COLLATE "C" ~ '^[a-zA-Z0-9][a-zA-Z0-9_.-]+$')
        OR (runtime_type = 'SYSTEMD'
            AND normalized_selector COLLATE "C" ~ '^[a-zA-Z0-9_.:-]+(@[a-zA-Z0-9_.:-]+)?[.]service$')
    )
);

CREATE INDEX ix_game_server_host_created ON game_server (host_id, created_at DESC, id DESC);
