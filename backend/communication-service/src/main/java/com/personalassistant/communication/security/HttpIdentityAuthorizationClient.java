package com.personalassistant.communication.security;

import com.personalassistant.communication.api.CommunicationException;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class HttpIdentityAuthorizationClient implements IdentityAuthorizationClient {
    private final RestClient restClient;

    public HttpIdentityAuthorizationClient(@Value("${security.identity.base-url}") String identityBaseUrl) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(3));
        this.restClient = RestClient.builder().baseUrl(identityBaseUrl).requestFactory(requestFactory).build();
    }

    @Override
    public IdentityAuthorization authorize(String accessToken) {
        try {
            IdentityAuthorization authorization = restClient.get()
                    .uri("/api/v1/identity/me/authorization")
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .retrieve()
                    .body(IdentityAuthorization.class);
            if (authorization == null) {
                throw unavailable();
            }
            return authorization;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().is4xxClientError()) {
                throw new CommunicationException(HttpStatus.FORBIDDEN, "ACCOUNT_NOT_ACTIVE",
                        "Application identity is not authorized");
            }
            throw unavailable();
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static CommunicationException unavailable() {
        return new CommunicationException(HttpStatus.SERVICE_UNAVAILABLE, "IDENTITY_SERVICE_UNAVAILABLE",
                "Current application authorization could not be verified");
    }
}
