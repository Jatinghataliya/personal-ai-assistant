package com.personalassistant.messaging;

import java.util.UUID;

/**
 * Implementations must durably coordinate the idempotency marker with the
 * business side effect, normally in the consumer service's own transaction.
 */
public interface EventIdempotencyStore {
    boolean executeOnce(UUID eventId, CheckedEventAction action) throws Exception;

    @FunctionalInterface
    interface CheckedEventAction {
        void run() throws Exception;
    }
}
