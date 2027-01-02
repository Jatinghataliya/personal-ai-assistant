package com.personalassistant.orchestration.client;

import com.personalassistant.orchestration.api.AiConversationException;
import com.personalassistant.orchestration.security.ServiceAccessTokenProvider;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class CommunicationServiceClient {
    private final RestClient client;
    private final ServiceAccessTokenProvider serviceTokens;

    public CommunicationServiceClient(RestClient.Builder builder, ServiceAccessTokenProvider serviceTokens,
                                      @Value("${conversation.communication-service-url}") String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(java.time.Duration.ofSeconds(2));
        factory.setReadTimeout(java.time.Duration.ofSeconds(8));
        this.client = builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
        this.serviceTokens = serviceTokens;
    }

    public TurnReservation reserve(String userToken, UUID conversationId, UUID key, String content) {
        try {
            return client.post().uri("/api/v1/conversations/{id}/turns", conversationId)
                    .header("Authorization", "Bearer " + serviceTokens.accessToken())
                    .header("X-User-Authorization", "Bearer " + userToken)
                    .header("Idempotency-Key", key.toString())
                    .body(new BeginTurn(content)).retrieve().body(TurnReservation.class);
        } catch (RestClientResponseException exception) {
            throw mapPublicFailure(exception);
        } catch (RestClientException exception) {
            throw new AiConversationException(HttpStatus.SERVICE_UNAVAILABLE, "COMMUNICATION_UNAVAILABLE", "Conversation service is temporarily unavailable.");
        }
    }

    public List<Message> recentContext(String userToken, UUID conversationId, int limit) {
        try {
            List<Message> messages = client.get().uri(uri -> uri.path("/api/v1/conversations/{id}/context")
                            .queryParam("limit", limit).build(conversationId))
                    .header("Authorization", "Bearer " + serviceTokens.accessToken())
                    .header("X-User-Authorization", "Bearer " + userToken)
                    .retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() { });
            return messages == null ? List.of() : messages;
        } catch (RestClientResponseException exception) {
            throw mapPublicFailure(exception);
        } catch (RestClientException exception) {
            throw new AiConversationException(HttpStatus.SERVICE_UNAVAILABLE, "COMMUNICATION_UNAVAILABLE", "Conversation service is temporarily unavailable.");
        }
    }

    public TurnClaim claim(UUID turnId) {
        return internalPost("/internal/v1/conversation-turns/{id}/claim", turnId, null, TurnClaim.class);
    }

    public Message complete(UUID turnId, UUID claimToken, String content) {
        return internalPost("/internal/v1/conversation-turns/{id}/complete", turnId,
                new CompleteTurn(claimToken, content), Message.class);
    }

    public void release(UUID turnId, UUID claimToken) {
        internalPost("/internal/v1/conversation-turns/{id}/release", turnId, new ReleaseTurn(claimToken), Void.class);
    }

    private <T> T internalPost(String path, UUID turnId, Object body, Class<T> responseType) {
        try {
            var request = client.post().uri(path, turnId)
                    .header("Authorization", "Bearer " + serviceTokens.accessToken());
            if (body != null) request.body(body);
            return request.retrieve().body(responseType);
        } catch (RestClientResponseException exception) {
            throw mapInternalFailure(exception);
        } catch (RestClientException exception) {
            throw new AiConversationException(HttpStatus.SERVICE_UNAVAILABLE, "COMMUNICATION_UNAVAILABLE", "Conversation service is temporarily unavailable.");
        }
    }

    private AiConversationException mapPublicFailure(RestClientResponseException exception) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode().value());
        if (status == HttpStatus.CONFLICT) return new AiConversationException(status, "TURN_CONFLICT", "This conversation already has an active turn or the idempotency key was reused with different content.");
        if (status == HttpStatus.NOT_FOUND) return new AiConversationException(status, "CONVERSATION_NOT_FOUND", "The conversation was not found.");
        if (status == HttpStatus.FORBIDDEN) return new AiConversationException(status, "IDENTITY_NOT_ACTIVE", "An active application identity is required.");
        return new AiConversationException(status != null && status.is4xxClientError() ? status : HttpStatus.SERVICE_UNAVAILABLE,
                "COMMUNICATION_UNAVAILABLE", "Conversation service is temporarily unavailable.");
    }

    private AiConversationException mapInternalFailure(RestClientResponseException exception) {
        if (exception.getStatusCode().value() == 409) return new AiConversationException(HttpStatus.CONFLICT, "TURN_BUSY", "The conversation turn is already being processed.");
        return new AiConversationException(HttpStatus.SERVICE_UNAVAILABLE, "COMMUNICATION_UNAVAILABLE", "Conversation service is temporarily unavailable.");
    }

    public record Message(UUID messageId, UUID conversationId, long sequenceNumber, String role, String content,
                          java.time.Instant createdAt) { }
    public record TurnReservation(UUID turnId, String status, Message userMessage, Message assistantMessage) { }
    public record TurnClaim(UUID turnId, String status, UUID claimToken, Message userMessage, Message assistantMessage) { }
    private record BeginTurn(String content) { }
    private record CompleteTurn(UUID claimToken, String content) { }
    private record ReleaseTurn(UUID claimToken) { }
}
