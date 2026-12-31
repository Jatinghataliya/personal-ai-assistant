package com.personalassistant.identity.security;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

public record AuthenticatedIdentity(String issuer, String subject) {

    public static AuthenticatedIdentity from(JwtAuthenticationToken authentication) {
        return new AuthenticatedIdentity(authentication.getToken().getIssuer().toString(),
                authentication.getToken().getSubject());
    }
}
