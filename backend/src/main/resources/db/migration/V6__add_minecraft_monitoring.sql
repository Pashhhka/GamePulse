ALTER TABLE monitoring_config DROP CONSTRAINT ck_monitoring_config_game;
ALTER TABLE monitoring_config ADD CONSTRAINT ck_monitoring_config_game CHECK (
    (game_address IS NULL AND game_port IS NULL)
    OR (game_address IS NOT NULL AND game_address IN ('127.0.0.1', '::1')
        AND game_port IS NOT NULL AND game_port BETWEEN 1 AND 65535)
);

ALTER TABLE metric_series DROP CONSTRAINT metric_series_check1;
ALTER TABLE metric_series ADD CONSTRAINT ck_metric_series_type CHECK (
    metric_type IN ('CPU_USAGE', 'MEMORY_USED_BYTES')
    OR (host_id IS NOT NULL AND metric_type IN ('MEMORY_TOTAL_BYTES', 'DISK_USED_BYTES', 'DISK_TOTAL_BYTES'))
    OR (game_server_id IS NOT NULL AND metric_type IN ('PLAYERS_ONLINE', 'PLAYERS_MAX'))
);

ALTER TABLE runtime_observation ADD COLUMN game_interface_status VARCHAR(14) NOT NULL DEFAULT 'NOT_APPLICABLE'
    CHECK (game_interface_status IN ('NOT_APPLICABLE', 'UNKNOWN', 'AVAILABLE', 'UNAVAILABLE'));

ALTER TABLE runtime_observation ALTER COLUMN game_interface_status DROP DEFAULT;
