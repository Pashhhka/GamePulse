package com.gamepulse.inventory.api;

import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.monitoring.domain.Metrics;
import com.gamepulse.monitoring.domain.Metrics.GameInterfaceStatus;
import com.gamepulse.monitoring.domain.Metrics.Packet;
import com.gamepulse.monitoring.domain.Metrics.RuntimeStatus;
import com.gamepulse.monitoring.domain.Metrics.Scope;
import com.gamepulse.monitoring.domain.Metrics.Type;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.Map;

import static com.gamepulse.inventory.api.InventoryRequests.*;
import static com.gamepulse.inventory.application.InventoryFailure.Reason.INVALID_REQUEST;

final class MetricsRequests {
    private MetricsRequests() { }

    static Packet packet(JsonNode body) {
        fields(body, "configVersion", "collectedAt", "hostMetrics", "runtimeMetrics",
                "gameMetrics", "runtimeStatus", "gameInterfaceStatus");
        int version = integer(body.get("configVersion"));
        if (version < 1) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        var host = values(body.get("hostMetrics"), Scope.HOST);
        requireOrdered(host, Type.MEMORY_USED_BYTES, Type.MEMORY_TOTAL_BYTES);
        requireOrdered(host, Type.DISK_USED_BYTES, Type.DISK_TOTAL_BYTES);
        return new Packet(version, instant(text(body, "collectedAt", true)), host,
                values(body.get("runtimeMetrics"), Scope.RUNTIME),
                values(body.get("gameMetrics"), Scope.GAME),
                enumValue(RuntimeStatus.class, text(body, "runtimeStatus", true)),
                enumValue(GameInterfaceStatus.class, text(body, "gameInterfaceStatus", true)));
    }

    static Instant instant(String value) {
        try {
            return Instant.parse(value).truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeParseException invalid) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
    }

    private static Map<Type, Double> values(JsonNode section, Scope scope) {
        var result = new EnumMap<Type, Double>(Type.class);
        if (section == null) {
            return result;
        }
        if (!section.isObject()) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        for (Type type : Type.values()) {
            if (!type.supports(scope) || !section.has(type.field())) {
                continue;
            }
            JsonNode node = section.get(type.field());
            if (type == Type.CPU_USAGE) {
                if (!node.isNumber() || !Double.isFinite(node.asDouble()) || node.asDouble() < 0 || node.asDouble() > 100) {
                    throw new InventoryFailure(INVALID_REQUEST);
                }
            } else if (!node.isIntegralNumber() || !node.canConvertToLong() || node.asLong() < 0
                    || node.asLong() > (scope == Scope.GAME ? Integer.MAX_VALUE : Metrics.MAX_BYTES)) {
                throw new InventoryFailure(INVALID_REQUEST);
            }
            result.put(type, node.asDouble());
        }
        if (result.size() != section.size()) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        return result;
    }

    private static void requireOrdered(Map<Type, Double> values, Type used, Type total) {
        if (values.containsKey(used) && values.containsKey(total) && values.get(used) > values.get(total)) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
    }
}
