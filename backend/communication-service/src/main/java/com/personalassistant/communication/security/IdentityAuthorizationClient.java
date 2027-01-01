package com.personalassistant.communication.security;

public interface IdentityAuthorizationClient {
    IdentityAuthorization authorize(String accessToken);

    record IdentityAuthorization(java.util.UUID userId, String status) {
    }
}
