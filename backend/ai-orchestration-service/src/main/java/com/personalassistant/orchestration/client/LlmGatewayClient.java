package com.personalassistant.orchestration.client;

import com.personalassistant.orchestration.api.AiConversationException;
import com.personalassistant.orchestration.security.ServiceAccessTokenProvider;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class LlmGatewayClient {
    private final RestClient client;
    private final ServiceAccessTokenProvider serviceTokens;

    public LlmGatewayClient(RestClient.Builder builder, ServiceAccessTokenProvider serviceTokens,
                            @Value("${conversation.llm-gateway-url}") String baseUrl,
                            @Value("${conversation.request-timeout:85s}") java.time.Duration timeout) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(java.time.Duration.ofSeconds(2));
        factory.setReadTimeout(timeout);
        this.client = builder.clone().baseUrl(baseUrl).requestFactory(factory).build();
        this.serviceTokens = serviceTokens;
    }

    public Completion complete(String systemInstruction, List<Message> messages, int maxTokens) {
        try {
            Completion result = client.post().uri("/internal/v1/chat/completions")
                    .header("Authorization", "Bearer " + serviceTokens.accessToken())
                    .body(new CompletionRequest(systemInstruction, messages, maxTokens)).retrieve().body(Completion.class);
            if (result == null || result.content() == null || result.content().isBlank()) {
                throw new AiConversationException(HttpStatus.BAD_GATEWAY, "EMPTY_MODEL_RESPONSE", "The model did not return a usable response.");
            }
            return result;
        } catch (RestClientResponseException exception) {
            int code = exception.getStatusCode().value();
            HttpStatus status = code == 504 ? HttpStatus.GATEWAY_TIMEOUT
                    : code == 429 ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.BAD_GATEWAY;
            throw new AiConversationException(status, code == 429 ? "MODEL_CAPACITY_EXCEEDED" : "MODEL_UNAVAILABLE",
                    code == 429 ? "The model is at capacity. Try again shortly." : "The model provider is temporarily unavailable.");
        } catch (RestClientException exception) {
            throw new AiConversationException(HttpStatus.GATEWAY_TIMEOUT, "MODEL_TIMEOUT", "The model request timed out.");
        }
    }

    public record Message(String role, String content) { }
    public record CompletionRequest(String systemInstruction, List<Message> messages, Integer maxTokens) { }
    public record Completion(String content, String model, Usage usage, int messagesIncluded) { }
    public record Usage(Integer promptTokens, Integer completionTokens, Integer totalTokens) { }
}
