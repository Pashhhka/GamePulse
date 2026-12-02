package com.gamepulse.monitoring.infrastructure;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class MetricRetention {
    private static final int BATCH_SIZE = 5_000;
    private static final int MAX_BATCHES = 100;

    private final JdbcMetrics metrics;
    private final Clock clock;

    MetricRetention(JdbcMetrics metrics, Clock clock) {
        this.metrics = metrics;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
    void expire() {
        var cutoff = clock.instant().minus(Duration.ofDays(7));
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            if (metrics.deleteExpired(cutoff, BATCH_SIZE) < BATCH_SIZE) {
                break;
            }
        }
    }
}
