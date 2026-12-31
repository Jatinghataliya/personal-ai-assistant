package com.personalassistant.identity.keycloak;

public record KeycloakUser(String id, boolean enabled, String email, String firstName, String lastName) {
    public String displayName() {
        String name = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
        return name.isEmpty() ? null : name;
    }
}
