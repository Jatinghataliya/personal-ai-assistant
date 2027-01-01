package com.personalassistant.messaging;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class EventEnvelopeSchemaTest {
    private static final String SCHEMA_ID = "https://personal-ai-assistant.local/schemas/event-envelope-1.0.json";
    private static Schema schema;
    private static JsonMapper jsonMapper;

    @BeforeAll
    static void loadVersionedSchema() throws Exception {
        String schemaJson = Files.readString(Path.of("..", "..", "contracts", "events", "event-envelope.schema.json"));
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                builder -> builder.schemas(Map.of(SCHEMA_ID, schemaJson)));
        schema = registry.getSchema(SchemaLocation.of(SCHEMA_ID));
        jsonMapper = JsonMapper.builder().build();
    }

    @Test
    void serializedEventEnvelopeMatchesThePublishedSchema() {
        assertTrue(schema.validate(jsonMapper.writeValueAsString(event()), InputFormat.JSON).isEmpty());
    }

    @Test
    void rejectsMissingRequiredFieldsAndMalformedPayload() {
        assertFalse(schema.validate("{}", InputFormat.JSON).isEmpty());
        String malformedPayload = jsonMapper.writeValueAsString(event())
                .replace("\"payload\":{}", "\"payload\":[]");
        assertFalse(schema.validate(malformedPayload, InputFormat.JSON).isEmpty());
    }

    @Test
    void acceptsUnknownOptionalFieldsForForwardCompatibleConsumers() {
        String json = jsonMapper.writeValueAsString(event());
        String extended = json.substring(0, json.length() - 1) + ",\"futureOptionalField\":\"ignored\"}";
        assertTrue(schema.validate(extended, InputFormat.JSON).isEmpty());
    }

    private static EventEnvelope event() {
        return new EventEnvelope(UUID.randomUUID(), "test.event", "1.0", Instant.parse("2026-01-01T00:00:00Z"),
                "test-producer", "TestAggregate", UUID.randomUUID(), UUID.randomUUID(), Map.of());
    }
}
