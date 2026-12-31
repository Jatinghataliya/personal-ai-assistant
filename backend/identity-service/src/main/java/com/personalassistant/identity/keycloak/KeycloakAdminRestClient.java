package com.personalassistant.identity.keycloak;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
public class KeycloakAdminRestClient implements KeycloakIdentityAdmin {
    private static final String REGISTRATION_ID = "keycloak-admin";

    private final RestClient restClient;
    private final OAuth2AuthorizedClientManager authorizedClientManager;
    private final String realm;
    private final String apiClientId;
    private volatile String apiClientUuid;

    public KeycloakAdminRestClient(
            RestClient keycloakAdminHttpRestClient,
            OAuth2AuthorizedClientManager authorizedClientManager,
            @Value("${identity.keycloak.realm}") String realm,
            @Value("${identity.keycloak.api-client-id}") String apiClientId) {
        this.restClient = keycloakAdminHttpRestClient;
        this.authorizedClientManager = authorizedClientManager;
        this.realm = realm;
        this.apiClientId = apiClientId;
    }

    @Override
    public Optional<KeycloakUser> findUser(String subject) {
        try {
            KeycloakUser user = authorizedRequest().uri("/admin/realms/{realm}/users/{id}", realm, subject)
                    .retrieve()
                    .body(KeycloakUser.class);
            return Optional.ofNullable(user);
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                return Optional.empty();
            }
            throw exception;
        }
    }

    @Override
    public void setUserEnabled(String subject, boolean enabled) {
        JsonNode current = authorizedRequest().uri("/admin/realms/{realm}/users/{id}", realm, subject)
                .retrieve().body(JsonNode.class);
        if (current == null || current.isNull()) {
            throw new IllegalStateException("Keycloak user was not returned");
        }
        if (!current.isObject()) {
            throw new IllegalStateException("Keycloak user representation was invalid");
        }
        ObjectNode updated = (ObjectNode) current;
        updated.put("enabled", enabled);
        authorizedRequest(org.springframework.http.HttpMethod.PUT).uri("/admin/realms/{realm}/users/{id}", realm, subject)
                .body(updated)
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public void reconcileApplicationRoles(String subject, Set<String> desiredRoles) {
        String clientUuid = apiClientUuid();
        String path = "/admin/realms/{realm}/users/{userId}/role-mappings/clients/{clientId}";
        ClientRole[] currentResponse = authorizedRequest().uri(path, realm, subject, clientUuid)
                .retrieve().body(ClientRole[].class);
        List<ClientRole> current = currentResponse == null ? List.of() : Arrays.asList(currentResponse);
        Set<String> actualRoles = new HashSet<>();
        for (ClientRole role : current) {
            actualRoles.add(role.name());
        }

        for (String desired : desiredRoles) {
            if (!actualRoles.contains(desired)) {
                ClientRole role = findClientRole(clientUuid, desired);
                authorizedRequest(org.springframework.http.HttpMethod.POST).uri(path, realm, subject, clientUuid)
                        .body(List.of(role)).retrieve().toBodilessEntity();
            }
        }
        for (ClientRole actual : current) {
            if (!desiredRoles.contains(actual.name())) {
                authorizedRequest(org.springframework.http.HttpMethod.DELETE).uri(path, realm, subject, clientUuid)
                        .body(List.of(actual)).retrieve().toBodilessEntity();
            }
        }
    }

    private ClientRole findClientRole(String clientUuid, String roleName) {
        try {
            ClientRole role = authorizedRequest()
                    .uri("/admin/realms/{realm}/clients/{clientId}/roles/{roleName}", realm, clientUuid, roleName)
                    .retrieve().body(ClientRole.class);
            if (role == null) {
                throw new IllegalStateException("Keycloak API role was not returned");
            }
            return role;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode().value() == 404) {
                throw new IllegalStateException("Configured Keycloak application role is missing");
            }
            throw exception;
        }
    }

    private String apiClientUuid() {
        String current = apiClientUuid;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (apiClientUuid == null) {
                ClientRepresentation[] clients = authorizedRequest()
                        .uri(uriBuilder -> uriBuilder.path("/admin/realms/{realm}/clients")
                                .queryParam("clientId", apiClientId).build(realm))
                        .retrieve().body(ClientRepresentation[].class);
                if (clients == null || clients.length != 1) {
                    throw new IllegalStateException("Keycloak API client is missing or ambiguous");
                }
                apiClientUuid = clients[0].id();
            }
            return apiClientUuid;
        }
    }

    private RestClient.RequestBodyUriSpec authorizedRequest() {
        return authorizedRequest(org.springframework.http.HttpMethod.GET);
    }

    private RestClient.RequestBodyUriSpec authorizedRequest(org.springframework.http.HttpMethod method) {
        var client = authorizedClientManager.authorize(OAuth2AuthorizeRequest
                .withClientRegistrationId(REGISTRATION_ID)
                .principal("identity-service")
                .build());
        if (client == null || client.getAccessToken() == null) {
            throw new IllegalStateException("Keycloak Admin API client credentials are unavailable");
        }
        RestClient.RequestBodyUriSpec request = restClient.method(method);
        request.headers(headers -> headers.setBearerAuth(client.getAccessToken().getTokenValue()));
        return request;
    }

    private record ClientRepresentation(String id, String clientId) {
    }

    private record ClientRole(String id, String name, boolean clientRole, String containerId) {
    }
}
