package com.personalassistant.communication.domain;

import java.time.Instant;
import java.util.UUID;

public record Conversation(UUID conversationId, String title, String status,
                           Instant createdAt, Instant updatedAt, long messageCount) {
}
