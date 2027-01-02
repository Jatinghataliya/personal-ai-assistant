package com.personalassistant.llmgateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.ai.model.chat=none", "management.endpoint.health.show-details=never"})
class InternalChatSecurityIntegrationTest {
    private static final Instant NOW = Instant.now();
    private static final String BODY = "{\"systemInstruction\":\"Be accurate\",\"messages\":[{\"role\":\"USER\",\"content\":\"Hello\"}]}";
    @LocalServerPort
    private int port;
    @MockitoBean
    private JwtDecoder jwtDecoder;
    @MockitoBean
    private ChatModel model;
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void configureTokensAndModel() throws Exception {
        when(jwtDecoder.decode("service-token")).thenReturn(jwt("service-token", "ai-orchestration-service"));
        when(jwtDecoder.decode("user-token")).thenReturn(jwt("user-token", "personal-assistant-web"));
        when(jwtDecoder.decode("metrics-token")).thenReturn(jwt("metrics-token", "prometheus-scraper"));
        when(jwtDecoder.decode("bad-token")).thenThrow(new JwtValidationException("invalid", List.of(new OAuth2Error("invalid_token"))));
        when(model.call(any(Prompt.class))).thenReturn(new ChatResponse(
                List.of(new Generation(new AssistantMessage("A real provider response in production")))));
    }

    @Test
    void internalChatRequiresTheOrchestrationServicePrincipal() throws Exception {
        assertEquals(401, request("/internal/v1/chat/completions", null));
        assertEquals(401, request("/internal/v1/chat/completions", "bad-token"));
        assertEquals(403, request("/internal/v1/chat/completions", "user-token"));
        assertEquals(200, request("/internal/v1/chat/completions", "service-token"));
    }

    @Test
    void prometheusMetricsAreLimitedToTheApprovedScraperClient() throws Exception {
        assertEquals(401, request("/actuator/prometheus", null));
        assertEquals(403, request("/actuator/prometheus", "user-token"));
        assertEquals(200, request("/actuator/prometheus", "metrics-token"));
    }

    private int request(String path, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (path.equals("/actuator/prometheus")) request.GET();
        else request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(BODY));
        if (token != null) request.header("Authorization", "Bearer " + token);
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static Jwt jwt(String token, String azp) {
        return Jwt.withTokenValue(token).header("alg", "RS256")
                .claim("iss", "http://localhost:8180/realms/personal-assistant-local")
                .claim("aud", List.of("assistant-api")).claim("azp", azp)
                .issuedAt(NOW).expiresAt(NOW.plusSeconds(300)).build();
    }
}
