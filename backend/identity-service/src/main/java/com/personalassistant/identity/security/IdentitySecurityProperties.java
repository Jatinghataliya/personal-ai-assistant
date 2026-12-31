package com.personalassistant.identity.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "identity.security")
public record IdentitySecurityProperties(String issuerUri, String apiAudience, String bootstrapToken) {
}
