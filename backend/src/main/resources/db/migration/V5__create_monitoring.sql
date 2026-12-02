CREATE TABLE metric_series (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    host_id UUID REFERENCES host (id) ON DELETE CASCADE,
    game_server_id UUID REFERENCES game_server (id) ON DELETE CASCADE,
    metric_type VARCHAR(24) NOT NULL,
    CHECK ((host_id IS NULL) <> (game_server_id IS NULL)),
    CHECK (metric_type IN ('CPU_USAGE', 'MEMORY_USED_BYTES') OR
        (host_id IS NOT NULL AND metric_type IN ('MEMORY_TOTAL_BYTES', 'DISK_USED_BYTES', 'DISK_TOTAL_BYTES')))
);

CREATE UNIQUE INDEX uk_metric_series_host ON metric_series (host_id, metric_type) WHERE host_id IS NOT NULL;
CREATE UNIQUE INDEX uk_metric_series_server ON metric_series (game_server_id, metric_type) WHERE game_server_id IS NOT NULL;

CREATE TABLE metric_sample (
    series_id BIGINT NOT NULL REFERENCES metric_series (id) ON DELETE CASCADE,
    recorded_at TIMESTAMPTZ NOT NULL,
    value DOUBLE PRECISION NOT NULL CHECK (value >= 0 AND value < 'Infinity'::DOUBLE PRECISION),
    source_agent_id UUID REFERENCES agent (id) ON DELETE SET NULL,
    received_at TIMESTAMPTZ NOT NULL,
    config_version INTEGER NOT NULL CHECK (config_version >= 1),
    PRIMARY KEY (series_id, recorded_at)
);

CREATE INDEX ix_metric_sample_recorded_at ON metric_sample (recorded_at);
CREATE INDEX ix_metric_sample_source_agent ON metric_sample (source_agent_id) WHERE source_agent_id IS NOT NULL;

CREATE TABLE host_metric_source (
    host_id UUID PRIMARY KEY REFERENCES host (id) ON DELETE CASCADE,
    agent_id UUID REFERENCES agent (id) ON DELETE SET NULL,
    activated_at TIMESTAMPTZ NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL CHECK (recorded_at >= activated_at),
    received_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_host_metric_source_agent ON host_metric_source (agent_id) WHERE agent_id IS NOT NULL;

CREATE TABLE runtime_observation (
    game_server_id UUID PRIMARY KEY REFERENCES game_server (id) ON DELETE CASCADE,
    recorded_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    config_version INTEGER NOT NULL CHECK (config_version >= 1),
    status VARCHAR(8) NOT NULL CHECK (status IN ('RUNNING', 'STOPPED', 'UNKNOWN'))
);
