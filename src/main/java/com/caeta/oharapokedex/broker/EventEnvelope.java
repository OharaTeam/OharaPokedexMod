package com.caeta.oharapokedex.broker;

import com.google.gson.JsonObject;

import java.time.Instant;
import java.util.Objects;

/**
 * Envelope JSON padrão para todos os eventos publicados pelo mod no RabbitMQ.
 */
public record EventEnvelope(
        String eventType,
        String timestamp,
        String serverId,
        String playerUuid,
        JsonObject payload
) {
    public EventEnvelope {
        Objects.requireNonNull(eventType, "eventType não deve estar vazio");
        Objects.requireNonNull(timestamp, "timestamp não deve estar vazio");
        Objects.requireNonNull(serverId, "serverId não deve estar vazio");
        Objects.requireNonNull(playerUuid, "playerUuid não deve estar vazio");
        Objects.requireNonNull(payload, "payload não deve estar vazio");
    }

    public static EventEnvelope of(String eventType, String serverId, String playerUuid, JsonObject payload) {
        return new EventEnvelope(eventType, Instant.now().toString(), serverId, playerUuid, payload);
    }

    public JsonObject toJsonObject() {
        JsonObject root = new JsonObject();
        root.addProperty("eventType", eventType);
        root.addProperty("timestamp", timestamp);
        root.addProperty("serverId", serverId);
        root.addProperty("playerUuid", playerUuid);
        root.add("payload", payload);
        return root;
    }

    public String toJsonString() {
        return toJsonObject().toString();
    }
}
