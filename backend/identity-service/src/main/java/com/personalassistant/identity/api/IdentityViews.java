package com.personalassistant.identity.api;

import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.domain.UserProfile;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;
import java.time.OffsetDateTime;

public final class IdentityViews {
    private IdentityViews() {
    }

    public record Profile(UUID userId, String email, String displayName, AccountStatus status,
                          OffsetDateTime createdAt, OffsetDateTime updatedAt) {
        public static Profile from(UserProfile profile) {
            return new Profile(profile.userId(), profile.email(), profile.displayName(), profile.status(),
                    profile.createdAt(), profile.updatedAt());
        }
    }

    public record Authorization(UUID userId, String status, Set<String> roles,
                                OffsetDateTime updatedAt) {
    }

    public record BootstrapResult(UUID userId, AccountStatus status, String grantedRole, String projectionStatus) {
    }

    public record ProjectionStatus(long pendingCount, long retryingCount, OffsetDateTime oldestPendingAt) {
    }
}
