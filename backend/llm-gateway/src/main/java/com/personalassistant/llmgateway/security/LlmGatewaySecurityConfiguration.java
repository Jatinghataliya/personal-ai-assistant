package com.personalassistant.llmgateway.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class LlmGatewaySecurityConfiguration {
    @Bean
    JwtDecoder jwtDecoder(@Value("${security.tokens.issuer-uri}") String issuer,
                          @Value("${security.tokens.api-audience}") String audience) {
        return new LazyOidcJwtDecoder(issuer, audience);
    }

    @Bean
    SecurityFilterChain resourceServerSecurityFilterChain(HttpSecurity http) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/prometheus").access(allowedClients("ai-orchestration-service", "prometheus-scraper"))
                        .anyRequest().access(allowedClients("ai-orchestration-service")))
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()))
                .build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> allowedClients(String... clientIds) {
        return (authentication, context) -> {
            var current = authentication.get();
            boolean allowed = current instanceof JwtAuthenticationToken token
                    && java.util.Arrays.asList(clientIds).contains(token.getToken().getClaimAsString("azp"));
            return new AuthorizationDecision(allowed);
        };
    }

    private static final class LazyOidcJwtDecoder implements JwtDecoder {
        private final String issuer;
        private final String audience;
        private volatile JwtDecoder delegate;

        private LazyOidcJwtDecoder(String issuer, String audience) {
            this.issuer = issuer;
            this.audience = audience;
        }

        @Override
        public Jwt decode(String token) {
            JwtDecoder current = delegate;
            if (current == null) {
                synchronized (this) {
                    if (delegate == null) {
                        NimbusJwtDecoder discovered = (NimbusJwtDecoder) JwtDecoders.fromIssuerLocation(issuer);
                        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> jwt.getAudience().contains(audience)
                                ? OAuth2TokenValidatorResult.success()
                                : OAuth2TokenValidatorResult.failure(new org.springframework.security.oauth2.core.OAuth2Error(
                                        "invalid_token", "Required API audience is missing", null));
                        discovered.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                                JwtValidators.createDefaultWithIssuer(issuer), audienceValidator));
                        delegate = discovered;
                    }
                    current = delegate;
                }
            }
            return current.decode(token);
        }
    }
}

