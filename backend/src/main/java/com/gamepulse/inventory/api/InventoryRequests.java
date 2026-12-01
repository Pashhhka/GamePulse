package com.gamepulse.inventory.api;

import com.gamepulse.agent.application.AgentProvisioning.InitialSettings;
import com.gamepulse.agent.application.AgentProvisioning.MinecraftInput;
import com.gamepulse.inventory.application.Inventory.MetadataPatch;
import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.inventory.domain.GameServer.GameType;
import com.gamepulse.inventory.domain.RuntimeSelection;
import com.gamepulse.inventory.domain.RuntimeSelection.Type;
import tools.jackson.databind.JsonNode;

import java.util.Set;
import java.util.UUID;

import static com.gamepulse.inventory.application.InventoryFailure.Reason.INVALID_REQUEST;

final class InventoryRequests {
    record ServerCreate(String name, String description, GameType gameType, RuntimeSelection runtime,
                        InitialSettings settings) {
    }

    private InventoryRequests() {
    }

    static UUID uuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equalsIgnoreCase(value)) {
                return id;
            }
        } catch (IllegalArgumentException invalid) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        throw new InventoryFailure(INVALID_REQUEST);
    }

    static void fields(JsonNode object, String... allowed) {
        if (object == null || !object.isObject() || !Set.of(allowed).containsAll(object.propertyNames())) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
    }

    static String text(JsonNode object, String key, boolean required) {
        JsonNode value = object.get(key);
        if (!required && (value == null || value.isNull())) {
            return null;
        }
        if (value == null || !value.isString()) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        return value.asString();
    }

    static MetadataPatch patch(JsonNode input) {
        fields(input, "name", "description");
        return new MetadataPatch(input.has("name") ? text(input, "name", true) : null,
                input.has("description"), text(input, "description", false));
    }

    static ServerCreate gameServer(JsonNode input) {
        fields(input, "name", "description", "gameType", "monitoringConfig");
        GameType game = enumValue(GameType.class, text(input, "gameType", true));
        JsonNode config = input.get("monitoringConfig");
        fields(config, "intervalSeconds", "runtimeType", "runtimeConfig", "gameConfig");
        RuntimeSelection selection = runtime(config);
        Integer interval = config.has("intervalSeconds") ? integer(config.get("intervalSeconds")) : null;
        return new ServerCreate(text(input, "name", true), text(input, "description", false), game, selection,
                new InitialSettings(interval, minecraft(config.get("gameConfig"))));
    }

    static RuntimeSelection runtime(JsonNode config) {
        Type type = enumValue(Type.class, text(config, "runtimeType", true));
        String selectorField = type == Type.DOCKER ? "containerName" : "unitName";
        JsonNode runtime = config.get("runtimeConfig");
        fields(runtime, selectorField);
        return new RuntimeSelection(type, text(runtime, selectorField, true));
    }

    static MinecraftInput minecraft(JsonNode config) {
        if (config == null || config.isNull()) {
            return null;
        }
        fields(config, "address", "port", "rconEnabled", "rconPort");
        JsonNode rcon = config.get("rconEnabled");
        if (rcon != null && !rcon.isBoolean()) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        JsonNode rconPort = config.get("rconPort");
        return new MinecraftInput(text(config, "address", true), integer(config.get("port")),
                rcon != null && rcon.booleanValue(), rconPort == null || rconPort.isNull() ? null : integer(rconPort));
    }

    static int integer(JsonNode value) {
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
        return value.asInt();
    }

    static <T extends Enum<T>> T enumValue(Class<T> type, String value) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException invalid) {
            throw new InventoryFailure(INVALID_REQUEST);
        }
    }
}
