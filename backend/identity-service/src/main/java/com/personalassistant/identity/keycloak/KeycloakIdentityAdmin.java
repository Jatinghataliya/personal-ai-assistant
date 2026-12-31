package com.personalassistant.identity.keycloak;

import java.util.Set;
import java.util.Optional;

public interface KeycloakIdentityAdmin {
    Optional<KeycloakUser> findUser(String subject);

    void setUserEnabled(String subject, boolean enabled);

    void reconcileApplicationRoles(String subject, Set<String> desiredRoles);
}
