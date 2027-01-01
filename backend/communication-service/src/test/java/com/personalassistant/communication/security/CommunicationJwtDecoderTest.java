package com.personalassistant.communication.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;

class CommunicationJwtDecoderTest {
    private static HttpServer server;
    private static RSAKey signingKey;
    private static String issuer;
    private static CommunicationSecurityConfiguration configuration;
    private static final AtomicReference<String> PUBLISHED_JWKS = new AtomicReference<>();

    @BeforeAll
    static void startOidcFixture() throws Exception {
        signingKey = new RSAKeyGenerator(2048).keyID("communication-test-key").generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/test";
        String discovery = "{\"issuer\":\"" + issuer + "\",\"jwks_uri\":\"" + issuer
                + "/protocol/openid-connect/certs\"}";
        PUBLISHED_JWKS.set(new JWKSet(signingKey.toPublicJWK()).toString());
        server.createContext("/realms/test/.well-known/openid-configuration", exchange -> respond(exchange, discovery));
        server.createContext("/realms/test/protocol/openid-connect/certs",
                exchange -> respond(exchange, PUBLISHED_JWKS.get()));
        server.start();
        configuration = new CommunicationSecurityConfiguration();
    }

    @AfterAll
    static void stopOidcFixture() {
        if (server != null) server.stop(0);
    }

    @Test
    void validatesSignatureIssuerExpiryAndAudience() throws Exception {
        var jwt = configuration.jwtDecoder(issuer, "assistant-api")
                .decode(token(signingKey, issuer, "assistant-api", Instant.now().plusSeconds(60)));
        assertEquals("subject-1", jwt.getSubject());
    }

    @Test
    void rejectsWrongAudience() throws Exception {
        assertThrows(JwtException.class, () -> configuration.jwtDecoder(issuer, "assistant-api")
                .decode(token(signingKey, issuer, "other-api", Instant.now().plusSeconds(60))));
    }

    @Test
    void rejectsWrongIssuer() throws Exception {
        assertThrows(JwtException.class, () -> configuration.jwtDecoder(issuer, "assistant-api")
                .decode(token(signingKey, "http://attacker.test/realm", "assistant-api", Instant.now().plusSeconds(60))));
    }

    @Test
    void rejectsExpiredTokenAndInvalidSignature() throws Exception {
        var decoder = configuration.jwtDecoder(issuer, "assistant-api");
        assertThrows(JwtException.class, () -> decoder.decode(
                token(signingKey, issuer, "assistant-api", Instant.now().minusSeconds(60))));
        RSAKey attackerKey = new RSAKeyGenerator(2048).keyID("attacker-key").generate();
        assertThrows(JwtException.class, () -> decoder.decode(
                token(attackerKey, issuer, "assistant-api", Instant.now().plusSeconds(60))));
    }

    private static String token(RSAKey key, String tokenIssuer, String audience, Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(tokenIssuer).subject("subject-1")
                .audience(List.of(audience)).issueTime(Date.from(Instant.now().minusSeconds(1)))
                .expirationTime(Date.from(expiresAt)).build();
        SignedJWT signed = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        signed.sign(new RSASSASigner(key));
        return signed.serialize();
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
