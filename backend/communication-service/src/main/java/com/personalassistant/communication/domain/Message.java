package com.personalassistant.communication.domain;

import java.time.Instant;
import java.util.UUID;

public record Message(UUID messageId, UUID conversationId, long sequenceNumber,
                      String role, String content, Instant createdAt) {
}
