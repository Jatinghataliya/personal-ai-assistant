package com.personalassistant.orchestration.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personalassistant.orchestration.api.AiConversationException;
import com.personalassistant.orchestration.client.CommunicationServiceClient;
import com.personalassistant.orchestration.client.LlmGatewayClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiConversationServiceTest {
    @Mock CommunicationServiceClient communication;
    @Mock LlmGatewayClient llm;
    AiConversationService service;
    UUID conversationId;
    UUID turnId;
    UUID claimToken;
    UUID key;
    CommunicationServiceClient.Message userMessage;
    CommunicationServiceClient.Message assistantMessage;

    @BeforeEach
    void setUp() {
        service = new AiConversationService(communication, llm, new SimpleMeterRegistry(), 20, 8000, 1000);
        conversationId = UUID.randomUUID(); turnId = UUID.randomUUID(); claimToken = UUID.randomUUID(); key = UUID.randomUUID();
        userMessage = message("USER", "question"); assistantMessage = message("ASSISTANT", "answer");
    }

    @Test
    void completedIdempotentTurnReturnsExistingResponseWithoutCallingModel() {
        when(communication.reserve("user-token", conversationId, key, "question"))
                .thenReturn(new CommunicationServiceClient.TurnReservation(turnId, "COMPLETED", userMessage, assistantMessage));
        var response = service.send("user-token", conversationId, key, "question");
        assertEquals(assistantMessage, response.assistantMessage());
        verify(llm, never()).complete(any(), any(), any(Integer.class));
    }

    @Test
    void missingAssistantCanBeGeneratedAndPersisted() {
        when(communication.reserve("user-token", conversationId, key, "question"))
                .thenReturn(new CommunicationServiceClient.TurnReservation(turnId, "READY", userMessage, null));
        when(communication.claim(turnId)).thenReturn(new CommunicationServiceClient.TurnClaim(turnId, "PROCESSING", claimToken, userMessage, null));
        when(communication.recentContext("user-token", conversationId, 20)).thenReturn(List.of(userMessage));
        when(llm.complete(any(), any(), eq(1000))).thenReturn(new LlmGatewayClient.Completion("answer", "model", null, 1));
        when(communication.complete(turnId, claimToken, "answer")).thenReturn(assistantMessage);
        var response = service.send("user-token", conversationId, key, "question");
        assertEquals("answer", response.assistantMessage().content());
        verify(communication).complete(turnId, claimToken, "answer");
    }

    @Test
    void duplicateActiveTurnDoesNotInvokeModel() {
        when(communication.reserve("user-token", conversationId, key, "question"))
                .thenReturn(new CommunicationServiceClient.TurnReservation(turnId, "PROCESSING", userMessage, null));
        assertThrows(AiConversationException.class, () -> service.send("user-token", conversationId, key, "question"));
        verify(llm, never()).complete(any(), any(), any(Integer.class));
    }

    @Test
    void providerFailureReleasesClaimForSafeRetry() {
        when(communication.reserve("user-token", conversationId, key, "question"))
                .thenReturn(new CommunicationServiceClient.TurnReservation(turnId, "READY", userMessage, null));
        when(communication.claim(turnId)).thenReturn(new CommunicationServiceClient.TurnClaim(turnId, "PROCESSING", claimToken, userMessage, null));
        when(communication.recentContext("user-token", conversationId, 20)).thenReturn(List.of(userMessage));
        when(llm.complete(any(), any(), eq(1000))).thenThrow(new AiConversationException(org.springframework.http.HttpStatus.BAD_GATEWAY, "MODEL_UNAVAILABLE", "The model provider is temporarily unavailable."));
        assertThrows(AiConversationException.class, () -> service.send("user-token", conversationId, key, "question"));
        verify(communication).release(turnId, claimToken);
        verify(communication, never()).complete(eq(turnId), eq(claimToken), any());
    }

    private CommunicationServiceClient.Message message(String role, String content) {
        return new CommunicationServiceClient.Message(UUID.randomUUID(), conversationId, 1, role, content, Instant.now());
    }
}
