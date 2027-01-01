package com.personalassistant.communication.security;

import com.personalassistant.communication.api.CommunicationException;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
public class CurrentApplicationUser {
    private final IdentityAuthorizationClient identityClient;

    public CurrentApplicationUser(IdentityAuthorizationClient identityClient) {
        this.identityClient = identityClient;
    }

    public UUID requireActive(Jwt authentication) {
        IdentityAuthorizationClient.IdentityAuthorization authorization = identityClient.authorize(
                authentication.getTokenValue());
        if (authorization.userId() == null || !"ACTIVE".equals(authorization.status())) {
            throw new CommunicationException(HttpStatus.FORBIDDEN, "ACCOUNT_NOT_ACTIVE",
                    "Application identity is not authorized");
        }
        return authorization.userId();
    }
}
