package com.gamepulse.agent.infrastructure;

import com.gamepulse.agent.domain.MonitoringConfig;
import com.gamepulse.agent.domain.MonitoringConfig.MinecraftSettings;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "monitoring_config")
class MonitoringConfigEntity {
    @Id
    @Column(name = "game_server_id")
    private UUID gameServerId;
    @Column(nullable = false)
    private int version;
    @Column(name = "interval_seconds", nullable = false)
    private int intervalSeconds;
    @Column(name = "monitoring_enabled", nullable = false)
    private boolean monitoringEnabled;
    @Column(name = "game_address", length = 9)
    private String address;
    @Column(name = "game_port")
    private Integer port;
    @Column(name = "rcon_enabled")
    private Boolean rconEnabled;
    @Column(name = "rcon_port")
    private Integer rconPort;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MonitoringConfigEntity() {
    }

    MonitoringConfigEntity(MonitoringConfig config) {
        gameServerId = config.gameServerId();
        update(config);
    }

    void update(MonitoringConfig config) {
        version = config.version();
        intervalSeconds = config.intervalSeconds();
        monitoringEnabled = config.monitoringEnabled();
        updatedAt = config.updatedAt();
        if (config.gameConfig() != null) {
            address = config.gameConfig().address();
            port = config.gameConfig().port();
            rconEnabled = config.gameConfig().rconEnabled();
            rconPort = config.gameConfig().rconPort();
        } else {
            address = null;
            port = null;
            rconEnabled = null;
            rconPort = null;
        }
    }

    MonitoringConfig toDomain() {
        MinecraftSettings game = address == null ? null : new MinecraftSettings(address, port, rconEnabled, rconPort);
        return new MonitoringConfig(gameServerId, version, intervalSeconds, monitoringEnabled, game, updatedAt);
    }
}
