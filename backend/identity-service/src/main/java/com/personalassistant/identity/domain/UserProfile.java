package com.personalassistant.identity.domain;

import java.time.OffsetDateTime;
import java.util.UUID;

public record UserProfile(
        UUID userId,
        String issuer,
        String subject,
        String email,
        String displayName,
        AccountStatus status,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt) {
}
