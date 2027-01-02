package com.personalassistant.communication.security;

import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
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
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.HttpStatus;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CommunicationSecurityConfiguration {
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
                        .requestMatchers("/internal/**", "/api/v1/conversations/*/turns", "/api/v1/conversations/*/context")
                        .access(orchestrationClientOnly())
                        .anyRequest().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults())
                        .authenticationEntryPoint((request, response, exception) -> writeProblem(response,
                                HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "A valid bearer token is required"))
                        .accessDeniedHandler((request, response, exception) -> writeProblem(response,
                                HttpStatus.FORBIDDEN, "ACCESS_DENIED", "The request is not authorized")))
                .build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> orchestrationClientOnly() {
        return (authentication, context) -> {
            var current = authentication.get();
            boolean allowed = current instanceof JwtAuthenticationToken token
                    && "ai-orchestration-service".equals(token.getToken().getClaimAsString("azp"));
            return new AuthorizationDecision(allowed);
        };
    }

    private static void writeProblem(jakarta.servlet.http.HttpServletResponse response, HttpStatus status,
                                     String code, String detail) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + detail
                + "\",\"code\":\"" + code + "\"}");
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

