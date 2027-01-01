package com.personalassistant.llmgateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.assertEquals;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LlmGatewayApplicationTests {
    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void contextLoads() {
    }

    @Test
    void livenessAndReadinessArePublicButMetricsRequireBearerAuthentication() throws Exception {
        int liveness = getStatus("/actuator/health/liveness");
        int readiness = getStatus("/actuator/health/readiness");
        int metrics = getStatus("/actuator/prometheus");

        assertEquals(200, liveness);
        assertEquals(200, readiness);
        assertEquals(401, metrics);
    }

    private int getStatus(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
