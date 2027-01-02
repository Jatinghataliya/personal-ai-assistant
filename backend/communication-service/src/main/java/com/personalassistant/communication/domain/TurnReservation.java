package com.personalassistant.communication.domain;

import java.util.UUID;

public record TurnReservation(UUID turnId, String status, Message userMessage, Message assistantMessage) {
}
