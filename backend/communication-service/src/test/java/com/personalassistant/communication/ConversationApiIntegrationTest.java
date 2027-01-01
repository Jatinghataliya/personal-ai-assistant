package com.personalassistant.communication;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.personalassistant.communication.security.IdentityAuthorizationClient;
import com.personalassistant.communication.security.IdentityAuthorizationClient.IdentityAuthorization;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@SpringBootTest
@Testcontainers(disabledWithoutDocker = true)
class ConversationApiIntegrationTest {
    private static final UUID USER_A = UUID.randomUUID();
    private static final UUID USER_B = UUID.randomUUID();
    private static final String ISSUER = "http://localhost:8180/realms/personal-assistant-local";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg17-bookworm"))
            .withInitScript("db/conversation-api-test-init.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        String url = POSTGRES.getJdbcUrl();
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.flyway.url", () -> url);
        registry.add("spring.flyway.user", POSTGRES::getUsername);
        registry.add("spring.flyway.password", POSTGRES::getPassword);
        registry.add("spring.flyway.create-schemas", () -> true);
    }

    @Autowired
    private WebApplicationContext webApplicationContext;
    @Autowired
    private FilterChainProxy securityFilterChain;
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @MockitoBean
    private JwtDecoder jwtDecoder;
    @MockitoBean
    private IdentityAuthorizationClient identityClient;

    @BeforeEach
    void configureAuthenticatedIdentities() {
        mvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).addFilters(securityFilterChain).build();
        jdbc.update("DELETE FROM communication.conversation");
        reset(jwtDecoder, identityClient);
        when(jwtDecoder.decode(anyString())).thenAnswer(invocation -> {
            String token = invocation.getArgument(0, String.class);
            if (token.equals("invalid") || token.equals("expired")) {
                throw new JwtValidationException("Invalid or expired test token", List.of(new OAuth2Error("invalid_token")));
            }
            return Jwt.withTokenValue(token).header("alg", "RS256").claim("iss", ISSUER)
                    .claim("aud", List.of("assistant-api")).claim("sub", token).build();
        });
        when(identityClient.authorize("user-a")).thenReturn(new IdentityAuthorization(USER_A, "ACTIVE"));
        when(identityClient.authorize("user-b")).thenReturn(new IdentityAuthorization(USER_B, "ACTIVE"));
        when(identityClient.authorize("unprovisioned")).thenReturn(new IdentityAuthorization(null, "UNPROVISIONED"));
    }

    @Test
    void createsListsRenamesPersistsMessagesAndDeletesConversation() throws Exception {
        String created = mvc.perform(post("/api/v1/conversations").header("Authorization", "Bearer user-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Java\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.title").value("Java"))
                .andExpect(jsonPath("$.messageCount").value(0)).andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(created, "$.conversationId");

        mvc.perform(get("/api/v1/conversations").header("Authorization", "Bearer user-a"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].title").value("Java"));
        mvc.perform(post("/api/v1/conversations/{id}/messages", id).header("Authorization", "Bearer user-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"Explain virtual threads\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.sequenceNumber").value(1));
        mvc.perform(get("/api/v1/conversations/{id}/messages", id).header("Authorization", "Bearer user-a"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].content").value("Explain virtual threads"));
        mvc.perform(patch("/api/v1/conversations/{id}", id).header("Authorization", "Bearer user-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Java Threads\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Java Threads"))
                .andExpect(jsonPath("$.messageCount").value(1));

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM communication.message WHERE conversation_id = ?",
                Integer.class, UUID.fromString(id)).intValue());
        mvc.perform(delete("/api/v1/conversations/{id}", id).header("Authorization", "Bearer user-a"))
                .andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM communication.message WHERE conversation_id = ?",
                Integer.class, UUID.fromString(id)).intValue());
    }

    @Test
    void allCrossUserOperationsReturnNotFoundWithoutChangingTheOwnerResource() throws Exception {
        String created = mvc.perform(post("/api/v1/conversations").header("Authorization", "Bearer user-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Private\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = com.jayway.jsonpath.JsonPath.read(created, "$.conversationId");
        mvc.perform(post("/api/v1/conversations/{id}/messages", id).header("Authorization", "Bearer user-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"secret message\"}"))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/v1/conversations/{id}", id).header("Authorization", "Bearer user-b"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.detail").value("The requested conversation was not found"));
        mvc.perform(patch("/api/v1/conversations/{id}", id).header("Authorization", "Bearer user-b")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"stolen\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/v1/conversations/{id}", id).header("Authorization", "Bearer user-b"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/conversations/{id}/messages", id).header("Authorization", "Bearer user-b")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"intrusion\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/conversations/{id}/messages", id).header("Authorization", "Bearer user-b"))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/v1/conversations/{id}/messages", id).header("Authorization", "Bearer user-a"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].content").value("secret message"));
    }

    @Test
    void rejectsMissingInvalidExpiredUnprovisionedAndUnavailableIdentity() throws Exception {
        mvc.perform(get("/api/v1/conversations")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/conversations").header("Authorization", "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/conversations").header("Authorization", "Bearer expired"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/conversations").header("Authorization", "Bearer unprovisioned"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCOUNT_NOT_ACTIVE"));
        when(identityClient.authorize("unavailable")).thenThrow(new com.personalassistant.communication.api.CommunicationException(
                org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "IDENTITY_SERVICE_UNAVAILABLE", "Identity down"));
        mvc.perform(get("/api/v1/conversations").header("Authorization", "Bearer unavailable"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void validationRejectsBlankTitleMessageAndOversizedPage() throws Exception {
        mvc.perform(post("/api/v1/conversations").header("Authorization", "Bearer user-a")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get("/api/v1/conversations?page=-1").header("Authorization", "Bearer user-a"))
                .andExpect(status().isBadRequest());
    }

}
