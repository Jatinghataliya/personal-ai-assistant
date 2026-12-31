package com.personalassistant.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiGatewayApplicationTests {
    @LocalServerPort
    private int port;

    @Test
    void contextLoads() {
    }

    @Test
    void healthIsPublicButApiRoutesRequireBearerAuthentication() {
        client().get().uri("/actuator/health").exchange().expectStatus().isOk();
        client().get().uri("/api/v1/identity/me").exchange().expectStatus().isUnauthorized();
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

    private WebTestClient client() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }
}
