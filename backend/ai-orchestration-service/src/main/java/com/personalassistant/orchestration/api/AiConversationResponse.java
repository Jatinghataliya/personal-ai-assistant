package com.personalassistant.orchestration.api;

import com.personalassistant.orchestration.client.CommunicationServiceClient.Message;
import java.util.UUID;

public record AiConversationResponse(UUID conversationId, Message userMessage, Message assistantMessage,
                                     String model, Usage usage) {
    public record Usage(Integer promptTokens, Integer completionTokens, Integer totalTokens) { }
}
