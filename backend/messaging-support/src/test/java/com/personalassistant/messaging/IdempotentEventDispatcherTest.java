package com.personalassistant.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdempotentEventDispatcherTest {
    @Test
    void duplicateEventIdRunsBusinessActionOnlyOnce() throws Exception {
        Set<UUID> processed = new HashSet<>();
        EventIdempotencyStore store = (eventId, action) -> {
            if (processed.contains(eventId)) return false;
            action.run();
            processed.add(eventId);
            return true;
        };
        IdempotentEventDispatcher dispatcher = new IdempotentEventDispatcher(store);
        EventEnvelope event = event();
        int[] effects = {0};

        assertTrue(dispatcher.dispatch(event, () -> effects[0]++));
        assertFalse(dispatcher.dispatch(event, () -> effects[0]++));
        assertEquals(1, effects[0]);
    }

    @Test
    void failedActionIsNotMarkedProcessedAndCanBeRetried() throws Exception {
        Set<UUID> processed = new HashSet<>();
        EventIdempotencyStore store = (eventId, action) -> {
            if (processed.contains(eventId)) return false;
            action.run();
            processed.add(eventId);
            return true;
        };
        IdempotentEventDispatcher dispatcher = new IdempotentEventDispatcher(store);
        EventEnvelope event = event();

        assertThrows(IllegalStateException.class, () -> dispatcher.dispatch(event,
                () -> { throw new IllegalStateException("temporary failure"); }));
        assertTrue(dispatcher.dispatch(event, () -> { }));
    }

    private static EventEnvelope event() {
        return new EventEnvelope(UUID.randomUUID(), "test.event", "1.0", Instant.now(),
                "test-producer", "TestAggregate", UUID.randomUUID(), UUID.randomUUID(), Map.of());
    }
}
