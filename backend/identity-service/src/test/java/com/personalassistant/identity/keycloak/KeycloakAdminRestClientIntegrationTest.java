package com.personalassistant.identity.keycloak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import org.testcontainers.containers.wait.strategy.Wait;

@Testcontainers(disabledWithoutDocker = true)
class KeycloakAdminRestClientIntegrationTest {
    private static final String REALM = "personal-assistant-local";
    private static final String ADMIN_CLIENT_SECRET = secret();
    private static final String BOOTSTRAP_ADMIN_PASSWORD = secret();

    @Container
    private static final GenericContainer<?> KEYCLOAK = new GenericContainer<>(
            DockerImageName.parse("quay.io/keycloak/keycloak:26.7.4"))
            .withExposedPorts(8080, 9000)
            .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "m3-test-admin")
            .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", BOOTSTRAP_ADMIN_PASSWORD)
            .withEnv("KC_HTTP_ENABLED", "true")
            .withEnv("KC_HEALTH_ENABLED", "true")
            .withEnv("KC_HOSTNAME_STRICT", "false")
            .withEnv("IDENTITY_ADMIN_CLIENT_SECRET", ADMIN_CLIENT_SECRET)
            .withCopyFileToContainer(MountableFile.forHostPath(realmFile()),
                    "/opt/keycloak/data/import/personal-assistant-local-realm.json")
            .withCommand("start-dev", "--import-realm")
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).forStatusCode(200))
            .withStartupTimeout(Duration.ofMinutes(2));

    @Test
    void importedServiceClientCanVerifyUsersAndReconcileOnlyApiRoles() {
        String baseUrl = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        String tokenUri = baseUrl + "/realms/" + REALM + "/protocol/openid-connect/token";
        ClientRegistration registration = ClientRegistration.withRegistrationId("keycloak-admin")
                .clientId("identity-admin")
                .clientSecret(ADMIN_CLIENT_SECRET)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri(tokenUri)
                .build();
        var registrations = new InMemoryClientRegistrationRepository(registration);
        OAuth2AuthorizedClientService authorizedClients = new InMemoryOAuth2AuthorizedClientService(registrations);
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        RestClient restClient = RestClient.builder().baseUrl(baseUrl).build();
        KeycloakAdminRestClient admin = new KeycloakAdminRestClient(restClient, manager, REALM, "assistant-api");

        String subject = createUser(restClient, manager);
        assertTrue(admin.findUser(subject).orElseThrow().enabled());

        admin.reconcileApplicationRoles(subject, Set.of("USER", "OWNER"));
        assertEquals(Set.of("USER", "OWNER"), mappedRoleNames(restClient, manager, subject));

        admin.setUserEnabled(subject, false);
        assertEquals(false, admin.findUser(subject).orElseThrow().enabled());
        admin.reconcileApplicationRoles(subject, Set.of());
        assertEquals(Set.of(), mappedRoleNames(restClient, manager, subject));
    }

    @Test
    void importedProfileScopeIncludesSubjectInAccessTokens() {
        String baseUrl = "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
        RestClient client = RestClient.builder().baseUrl(baseUrl).build();
        String adminToken = passwordGrant(client, "/realms/master/protocol/openid-connect/token",
                "admin-cli", "m3-test-admin", BOOTSTRAP_ADMIN_PASSWORD);

        String clientId = "m8-sub-regression-" + UUID.randomUUID();
        client.post().uri("/admin/realms/{realm}/clients", REALM)
                .headers(headers -> headers.setBearerAuth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "clientId", clientId,
                        "protocol", "openid-connect",
                        "publicClient", true,
                        "enabled", true,
                        "standardFlowEnabled", false,
                        "directAccessGrantsEnabled", true,
                        "defaultClientScopes", List.of("profile", "email", "assistant-api-audience")))
                .retrieve().toBodilessEntity();

        String username = "m8-sub-regression-" + UUID.randomUUID();
        String password = secret();
        var response = client.post().uri("/admin/realms/{realm}/users", REALM)
                .headers(headers -> headers.setBearerAuth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "username", username,
                        "email", username + "@example.test",
                        "firstName", "M8",
                        "lastName", "Subject Regression",
                        "enabled", true,
                        "emailVerified", true,
                        "requiredActions", List.of(),
                        "credentials", List.of(Map.of("type", "password", "value", password, "temporary", false))))
                .retrieve().toBodilessEntity();
        String userId = response.getHeaders().getLocation().getPath();
        userId = userId.substring(userId.lastIndexOf('/') + 1);

        String accessToken = passwordGrant(client,
                "/realms/" + REALM + "/protocol/openid-connect/token",
                clientId, username, password);
        String[] tokenParts = accessToken.split("\\.");
        assertEquals(3, tokenParts.length, "Keycloak should issue a JWT access token");
        String claims = new String(Base64.getUrlDecoder().decode(tokenParts[1]), StandardCharsets.UTF_8);
        var subjectClaim = Pattern.compile("\"sub\"\\s*:\\s*\"([^\"]+)\"").matcher(claims);
        assertTrue(subjectClaim.find(), "Access token must contain the sub claim");
        assertEquals(userId, subjectClaim.group(1), "Access token subject must be the Keycloak user ID");
    }

    private static String passwordGrant(RestClient client, String path, String clientId,
            String username, String password) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "password");
        form.add("client_id", clientId);
        form.add("username", username);
        form.add("password", password);
        Map<?, ?> body = client.post().uri(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve().body(Map.class);
        return body.get("access_token").toString();
    }

    private static String createUser(RestClient client, OAuth2AuthorizedClientManager manager) {
        var credentials = serviceCredential(manager);
        var response = client.post().uri("/admin/realms/{realm}/users", REALM)
                .headers(headers -> headers.setBearerAuth(credentials))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("username", "m3-test-" + UUID.randomUUID(), "enabled", true))
                .retrieve().toBodilessEntity();
        var location = response.getHeaders().getLocation();
        return location.getPath().substring(location.getPath().lastIndexOf('/') + 1);
    }

    private static Set<String> mappedRoleNames(RestClient client, OAuth2AuthorizedClientManager manager, String subject) {
        String token = serviceCredential(manager);
        List<?> clients = client.get().uri(uriBuilder -> uriBuilder.path("/admin/realms/{realm}/clients")
                        .queryParam("clientId", "assistant-api").build(REALM))
                .headers(headers -> headers.setBearerAuth(token)).retrieve().body(List.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> applicationClient = (Map<String, Object>) clients.getFirst();
        String clientUuid = applicationClient.get("id").toString();
        List<?> roles = client.get()
                .uri("/admin/realms/{realm}/users/{userId}/role-mappings/clients/{clientId}", REALM, subject, clientUuid)
                .headers(headers -> headers.setBearerAuth(token)).retrieve().body(List.class);
        return roles.stream().map(role -> ((Map<?, ?>) role).get("name").toString()).collect(java.util.stream.Collectors.toSet());
    }

    private static String serviceCredential(OAuth2AuthorizedClientManager manager) {
        var client = manager.authorize(OAuth2AuthorizeRequest.withClientRegistrationId("keycloak-admin")
                .principal("identity-service-test").build());
        return client.getAccessToken().getTokenValue();
    }

    private static Path realmFile() {
        Path current = Path.of("").toAbsolutePath();
        Path realmPath = Path.of("infrastructure/docker/keycloak/realm/personal-assistant-local-realm.json");
        while (current != null && !java.nio.file.Files.isRegularFile(current.resolve(realmPath))) {
            current = current.getParent();
        }
        if (current == null) {
            throw new IllegalStateException("Could not find the local Keycloak realm export");
        }
        return current.resolve(realmPath);
    }

    private static String secret() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return java.util.HexFormat.of().formatHex(bytes);
    }
}
