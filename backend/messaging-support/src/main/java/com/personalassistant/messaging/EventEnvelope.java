package com.personalassistant.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record EventEnvelope(
        UUID eventId,
        String eventType,
        String schemaVersion,
        Instant occurredAt,
        String producer,
        String aggregateType,
        UUID aggregateId,
        UUID correlationId,
        Map<String, Object> payload) {

    public EventEnvelope {
        if (eventId == null || occurredAt == null || aggregateId == null || correlationId == null) {
            throw new IllegalArgumentException("Event identifiers and occurredAt are required");
        }
        requireText(eventType, "eventType");
        requireText(schemaVersion, "schemaVersion");
        requireText(producer, "producer");
        requireText(aggregateType, "aggregateType");
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
    }
}
