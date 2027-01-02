package com.personalassistant.orchestration.security;

import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.stereotype.Component;

@Component
public class ServiceAccessTokenProvider {
    private static final String REGISTRATION_ID = "ai-orchestration-service";
    private final OAuth2AuthorizedClientManager clients;

    public ServiceAccessTokenProvider(OAuth2AuthorizedClientManager clients) {
        this.clients = clients;
    }

    public String accessToken() {
        try {
            var request = OAuth2AuthorizeRequest.withClientRegistrationId(REGISTRATION_ID)
                    .principal(REGISTRATION_ID).build();
            var client = clients.authorize(request);
            if (client == null || client.getAccessToken() == null) {
                throw new IllegalStateException("Service authentication is unavailable");
            }
            return client.getAccessToken().getTokenValue();
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Service authentication is unavailable");
        }
    }
}
