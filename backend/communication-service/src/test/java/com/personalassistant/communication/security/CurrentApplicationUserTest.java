package com.personalassistant.communication.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.personalassistant.communication.api.CommunicationException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;

class CurrentApplicationUserTest {
    @Test
    void resolvesCurrentApplicationUserOnlyWhenIdentityIsActive() {
        UUID userId = UUID.randomUUID();
        Jwt authentication = authentication("valid");
        IdentityAuthorizationClient client = mock(IdentityAuthorizationClient.class);
        when(client.authorize("valid")).thenReturn(new IdentityAuthorizationClient.IdentityAuthorization(userId, "ACTIVE"));

        assertEquals(userId, new CurrentApplicationUser(client).requireActive(authentication));
    }

    @Test
    void failsClosedForUnprovisionedOrInactiveUsers() {
        Jwt authentication = authentication("token");
        IdentityAuthorizationClient client = mock(IdentityAuthorizationClient.class);
        when(client.authorize("token")).thenReturn(new IdentityAuthorizationClient.IdentityAuthorization(null, "UNPROVISIONED"));

        CommunicationException exception = assertThrows(CommunicationException.class,
                () -> new CurrentApplicationUser(client).requireActive(authentication));
        assertEquals(HttpStatus.FORBIDDEN, exception.status());
    }

    private static Jwt authentication(String token) {
        return Jwt.withTokenValue(token).header("alg", "RS256").claim("sub", "subject").build();
    }
}
