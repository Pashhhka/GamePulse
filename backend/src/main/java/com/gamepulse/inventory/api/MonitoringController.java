package com.gamepulse.inventory.api;

import com.gamepulse.bootstrap.MonitoringQueries;
import com.gamepulse.monitoring.domain.Metrics.History;
import com.gamepulse.monitoring.domain.Metrics.HostCurrent;
import com.gamepulse.monitoring.domain.Metrics.RuntimeCurrent;
import com.gamepulse.monitoring.domain.Metrics.Scope;
import com.gamepulse.monitoring.domain.Metrics.Type;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

import static com.gamepulse.inventory.api.InventoryRequests.enumValue;
import static com.gamepulse.inventory.api.InventoryRequests.uuid;

@RestController
@RequestMapping("/api/v1")
class MonitoringController {
    private final MonitoringQueries queries;

    MonitoringController(MonitoringQueries queries) {
        this.queries = queries;
    }

    @GetMapping("/hosts/{hostId}/metrics/current")
    HostCurrent host(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId) {
        return queries.host(owner(jwt), uuid(hostId));
    }

    @GetMapping("/game-servers/{serverId}/metrics/current")
    RuntimeCurrent server(@AuthenticationPrincipal Jwt jwt, @PathVariable String serverId) {
        return queries.server(owner(jwt), uuid(serverId));
    }

    @GetMapping("/hosts/{hostId}/metrics/history")
    History hostHistory(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId, @RequestParam String metricType,
                        @RequestParam String from, @RequestParam String to) {
        return history(jwt, Scope.HOST, hostId, metricType, from, to);
    }

    @GetMapping("/game-servers/{serverId}/metrics/history")
    History serverHistory(@AuthenticationPrincipal Jwt jwt, @PathVariable String serverId, @RequestParam String metricType,
                          @RequestParam String from, @RequestParam String to) {
        return history(jwt, Scope.RUNTIME, serverId, metricType, from, to);
    }

    private History history(Jwt jwt, Scope scope, String id, String type, String from, String to) {
        return queries.history(owner(jwt), scope, uuid(id), enumValue(Type.class, type),
                MetricsRequests.instant(from), MetricsRequests.instant(to));
    }

    private static UUID owner(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
