package com.personalassistant.communication.domain;

import java.util.UUID;

public record TurnClaim(UUID turnId, String status, UUID claimToken, Message userMessage, Message assistantMessage) {
}
