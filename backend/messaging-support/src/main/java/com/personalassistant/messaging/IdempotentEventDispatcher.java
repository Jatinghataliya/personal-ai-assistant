package com.personalassistant.messaging;

import java.util.Objects;
import org.springframework.stereotype.Component;

@Component
public class IdempotentEventDispatcher {
    private final EventIdempotencyStore idempotencyStore;

    public IdempotentEventDispatcher(EventIdempotencyStore idempotencyStore) {
        this.idempotencyStore = Objects.requireNonNull(idempotencyStore);
    }

    public boolean dispatch(EventEnvelope event, EventIdempotencyStore.CheckedEventAction action) throws Exception {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(action, "action");
        return idempotencyStore.executeOnce(event.eventId(), action);
    }
}
