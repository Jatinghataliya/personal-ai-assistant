package com.personalassistant.identity.security;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(IdentitySecurityProperties.class)
public class IdentitySecurityPropertiesConfiguration {
}
