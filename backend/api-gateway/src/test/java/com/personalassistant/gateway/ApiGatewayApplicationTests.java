package com.personalassistant.gateway;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.springframework.boot.test.context.TestConfiguration;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import reactor.core.publisher.Mono;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiGatewayApplicationTests {
    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private static final AtomicReference<com.sun.net.httpserver.Headers> LAST_DOWNSTREAM_HEADERS = new AtomicReference<>();
    private static final AtomicInteger SLOW_WRITE_REQUESTS = new AtomicInteger();
    private static final HttpServer DOWNSTREAM = downstreamServer();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void downstreamUrl(DynamicPropertyRegistry registry) {
        registry.add("COMMUNICATION_SERVICE_URL", () -> "http://localhost:" + DOWNSTREAM.getAddress().getPort());
        registry.add("spring.cloud.gateway.server.webflux.httpclient.response-timeout", () -> "500ms");
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.stop(0);
    }

    @Test
    void contextLoads() {
    }

    @Test
    void healthIsPublicButApiRoutesRequireBearerAuthentication() {
        client().get().uri("/actuator/health").exchange().expectStatus().isOk();
        client().get().uri("/api/v1/identity/me").header("X-Request-Id", "attacker-value").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().value("X-Request-Id", value -> {
                    assertNotEquals("attacker-value", value);
                    assertTrue(value.matches("[0-9a-f-]{36}"));
                });
    }

    @Test
    void malformedBearerAndCookieOnlyRequestsAreRejected() {
        client().get().uri("/api/v1/identity/me")
                .header("Authorization", "Bearer not-a-jwt")
                .exchange().expectStatus().isUnauthorized();
        client().get().uri("/api/v1/identity/me")
                .header("Cookie", "SESSION=attacker-controlled")
                .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void llmGatewayHasNoPublicGatewayRoute() {
        client().post().uri("/api/v1/llm/internal/v1/chat/completions")
                .header("Authorization", "Bearer valid-test-token")
                .exchange().expectStatus().isNotFound();
    }

    @Test
    void livenessAndReadinessArePublicAndPrometheusRequiresAuthentication() {
        client().get().uri("/actuator/health/liveness").exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");
        client().get().uri("/actuator/health/readiness").exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");
        client().get().uri("/actuator/prometheus").exchange().expectStatus().isUnauthorized();
        client().get().uri("/actuator/prometheus")
                .header("Authorization", "Bearer valid-test-token")
                .exchange().expectStatus().isOk()
                .expectBody(String.class).value(body -> assertTrue(body.contains("# HELP")));
    }

    @Test
    void bootstrapPostPassesEdgeAuthenticationWhileOtherMethodsRemainProtected() {
        client().post().uri("/api/v1/identity/bootstrap/owner").exchange()
                .expectStatus().value(status -> assertNotEquals(401, status));
        client().get().uri("/api/v1/identity/bootstrap/owner").exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void communicationRouteStripsIdentityHeadersAndPropagatesGeneratedCorrelationId() {
        client().get().uri("/api/v1/conversations/test")
                .header("Authorization", "Bearer valid-test-token")
                .header("traceparent", TRACEPARENT)
                .header("X-User-Id", "spoofed-user")
                .header("X-User-Roles", "OWNER")
                .header("X-Authenticated-User", "spoofed-authenticated-user")
                .header("X-Request-Id", "caller-controlled")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().value("X-Request-Id", value -> {
                    assertNotEquals("caller-controlled", value);
                    assertTrue(value.matches("[0-9a-f-]{36}"));
                });
        com.sun.net.httpserver.Headers received = LAST_DOWNSTREAM_HEADERS.get();
        assertEquals("Bearer valid-test-token", received.getFirst("Authorization"));
        assertNull(received.getFirst("X-User-Id"));
        assertNull(received.getFirst("X-User-Roles"));
        assertNull(received.getFirst("X-Authenticated-User"));
        assertTrue(received.getFirst("X-Request-Id").matches("[0-9a-f-]{36}"));
        assertTrue(received.getFirst("traceparent").matches("00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-01"));
    }

    @Test
    void corsAllowsOnlyTheConfiguredBrowserOriginWithoutCookies() {
        client().options().uri("/api/v1/identity/me")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "authorization")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:5173")
                .expectHeader().doesNotExist("Access-Control-Allow-Credentials");
        client().options().uri("/api/v1/identity/me")
                .header("Origin", "https://untrusted.example")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectHeader().doesNotExist("Access-Control-Allow-Origin");
    }

    @Test
    void corsAllowsIdempotencyKeyOnConversationPostPreflight() {
        client().options().uri("/api/v1/ai/conversations/test/messages")
                .header("Origin", "http://localhost:5173")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type,accept,x-request-id,idempotency-key")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:5173")
                .expectHeader().value("Access-Control-Allow-Headers", value -> {
                    String normalized = value.toLowerCase(java.util.Locale.ROOT);
                    assertTrue(normalized.contains("authorization"));
                    assertTrue(normalized.contains("content-type"));
                    assertTrue(normalized.contains("accept"));
                    assertTrue(normalized.contains("x-request-id"));
                    assertTrue(normalized.contains("idempotency-key"));
                    assertNotEquals("*", value);
                })
                .expectHeader().doesNotExist("Access-Control-Allow-Credentials");
    }

    @Test
    void downstreamTimeoutReturnsGatewayTimeoutAndDoesNotRetryWrite() {
        int before = SLOW_WRITE_REQUESTS.get();
        client().post().uri("/api/v1/conversations/slow")
                .header("Authorization", "Bearer valid-test-token")
                .exchange().expectStatus().isEqualTo(504);
        assertTrue(SLOW_WRITE_REQUESTS.get() - before == 1);
    }

    private WebTestClient client() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    private static HttpServer downstreamServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                LAST_DOWNSTREAM_HEADERS.set(exchange.getRequestHeaders());
                if ("/api/v1/conversations/slow".equals(exchange.getRequestURI().getPath())) {
                    SLOW_WRITE_REQUESTS.incrementAndGet();
                    try {
                        Thread.sleep(1_500);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                }
                byte[] body = "downstream-ok".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                try {
                    exchange.sendResponseHeaders(200, body.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(body);
                    }
                } catch (IOException ignored) {
                    // Gateway timeout closes its downstream connection after its configured deadline.
                }
            });
            server.start();
            return server;
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestDecoderConfiguration {
        @Bean
        @Primary
        ReactiveJwtDecoder testJwtDecoder() {
            return token -> {
                if (!token.equals("valid-test-token")) {
                    return Mono.error(new BadJwtException("Invalid test token"));
                }
                Instant now = Instant.now();
                return Mono.just(Jwt.withTokenValue(token).header("alg", "none")
                        .issuer("http://localhost:8180/realms/personal-assistant-local")
                        .audience(List.of("assistant-api")).subject("gateway-test-user")
                        .issuedAt(now.minusSeconds(1)).expiresAt(now.plusSeconds(60)).build());
            };
        }
    }
}
