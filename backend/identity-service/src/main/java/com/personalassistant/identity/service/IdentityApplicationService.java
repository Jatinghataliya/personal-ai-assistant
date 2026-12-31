package com.personalassistant.identity.service;

import com.personalassistant.identity.api.IdentityException;
import com.personalassistant.identity.api.IdentityViews;
import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.domain.UserProfile;
import com.personalassistant.identity.keycloak.KeycloakIdentityAdmin;
import com.personalassistant.identity.keycloak.KeycloakUser;
import com.personalassistant.identity.persistence.IdentityRepository;
import com.personalassistant.identity.persistence.IdentityRepository.ProjectionWork;
import com.personalassistant.identity.persistence.IdentityRepository.ProjectionSummary;
import com.personalassistant.identity.security.AuthenticatedIdentity;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityApplicationService {
    private static final Set<String> SUPPORTED_ROLES = Set.of("USER", "OWNER", "ADMIN");

    private final IdentityRepository repository;
    private final KeycloakIdentityAdmin keycloak;

    public IdentityApplicationService(IdentityRepository repository, KeycloakIdentityAdmin keycloak) {
        this.repository = repository;
        this.keycloak = keycloak;
    }

    @Transactional(readOnly = true)
    public IdentityViews.Profile currentProfile(AuthenticatedIdentity identity) {
        UserProfile profile = requireActiveProfile(identity);
        return IdentityViews.Profile.from(profile);
    }

    @Transactional(readOnly = true)
    public IdentityViews.Profile userProfile(AuthenticatedIdentity actor, UUID targetId) {
        requireOwner(actor);
        return IdentityViews.Profile.from(requireProfile(targetId));
    }

    @Transactional
    public IdentityViews.Profile updateCurrentProfile(AuthenticatedIdentity identity, String email, String displayName) {
        UserProfile current = requireActiveProfile(identity);
        UserProfile updated = repository.updateProfile(current.userId(), email, displayName);
        repository.audit(updated.userId(), updated.userId(), "USER", "PROFILE_UPDATED", null, null,
                current.status(), updated.status());
        return IdentityViews.Profile.from(updated);
    }

    @Transactional(readOnly = true)
    public IdentityViews.Authorization currentAuthorization(AuthenticatedIdentity identity) {
        Optional<UserProfile> profile = repository.findByIdentity(identity.issuer(), identity.subject());
        if (profile.isEmpty()) {
            return new IdentityViews.Authorization(null, "UNPROVISIONED", Set.of(), null);
        }
        UserProfile user = profile.get();
        Set<String> roles = user.status() == AccountStatus.ACTIVE
                ? repository.activeRoles(user.userId()) : Set.of();
        return new IdentityViews.Authorization(user.userId(), user.status().name(), roles, user.updatedAt());
    }

    @Transactional
    public IdentityViews.BootstrapResult bootstrapOwner(String issuer, String subject) {
        repository.acquireBootstrapLock();
        if (repository.hasActiveOwner()) {
            throw conflict("OWNER_ALREADY_BOOTSTRAPPED", "An active application owner already exists");
        }
        KeycloakUser external = requireEnabledKeycloakUser(subject);
        UserProfile profile = repository.findByIdentity(issuer, subject)
                .map(existing -> {
                    if (existing.status() == AccountStatus.DELETED) {
                        throw conflict("IDENTITY_DELETED", "A deleted identity cannot be bootstrapped again");
                    }
                    if (existing.status() != AccountStatus.ACTIVE) {
                        UserProfile active = repository.updateStatus(existing.userId(), AccountStatus.ACTIVE);
                        repository.enqueueProjection(active.userId(), "ENABLE_USER", null);
                        repository.audit(active.userId(), null, "BOOTSTRAP_OPERATOR", "ACCOUNT_ENABLED",
                                null, null, existing.status(), AccountStatus.ACTIVE);
                        return active;
                    }
                    return existing;
                })
                .orElseGet(() -> {
                    UserProfile created = repository.provision(issuer, subject, external.email(), external.displayName());
                    repository.audit(created.userId(), null, "BOOTSTRAP_OPERATOR", "USER_PROVISIONED",
                            null, null, null, AccountStatus.ACTIVE);
                    return created;
                });
        if (repository.grantRole(profile.userId(), "OWNER", null) == 1) {
            repository.enqueueProjection(profile.userId(), "GRANT_ROLE", "OWNER");
            repository.audit(profile.userId(), null, "BOOTSTRAP_OPERATOR", "OWNER_BOOTSTRAPPED",
                    "OWNER", "LOCAL_BOOTSTRAP", null, null);
        }
        return new IdentityViews.BootstrapResult(profile.userId(), profile.status(), "OWNER", "PENDING");
    }

    @Transactional
    public IdentityViews.Profile provisionUser(AuthenticatedIdentity actor, String subject) {
        UserProfile owner = requireOwner(actor);
        KeycloakUser external = requireEnabledKeycloakUser(subject);
        if (repository.findByIdentity(actor.issuer(), subject).isPresent()) {
            throw conflict("IDENTITY_ALREADY_LINKED", "This Keycloak identity is already mapped to an application user");
        }
        UserProfile profile = repository.provision(actor.issuer(), subject, external.email(), external.displayName());
        repository.grantRole(profile.userId(), "USER", owner.userId());
        repository.enqueueProjection(profile.userId(), "GRANT_ROLE", "USER");
        repository.audit(profile.userId(), owner.userId(), "USER", "USER_PROVISIONED",
                null, null, null, AccountStatus.ACTIVE);
        repository.audit(profile.userId(), owner.userId(), "USER", "ROLE_GRANTED",
                "USER", null, null, null);
        return IdentityViews.Profile.from(profile);
    }

    @Transactional
    public IdentityViews.Profile changeStatus(AuthenticatedIdentity actor, UUID targetId, AccountStatus requested) {
        UserProfile owner = requireOwner(actor);
        UserProfile target = requireProfile(targetId);
        if (requested == AccountStatus.PENDING) {
            throw new IdentityException(HttpStatus.BAD_REQUEST, "INVALID_ACCOUNT_TRANSITION", "PENDING is not an operator-set lifecycle state");
        }
        if (target.status() == AccountStatus.DELETED && requested != AccountStatus.DELETED) {
            throw conflict("DELETED_ACCOUNT_TERMINAL", "A deleted account cannot be reactivated");
        }
        if (target.status() == requested) {
            return IdentityViews.Profile.from(target);
        }
        if (target.status() == AccountStatus.ACTIVE && requested != AccountStatus.ACTIVE
                && repository.hasRole(targetId, "OWNER") && repository.activeOwnerCount() <= 1) {
            throw conflict("LAST_OWNER_PROTECTED", "The last active OWNER cannot be disabled or deleted");
        }
        UserProfile changed = repository.updateStatus(targetId, requested);
        String projectionOperation = requested == AccountStatus.ACTIVE ? "ENABLE_USER" : "DISABLE_USER";
        repository.enqueueProjection(changed.userId(), projectionOperation, null);
        String auditAction = switch (requested) {
            case ACTIVE -> "ACCOUNT_ENABLED";
            case DISABLED -> "ACCOUNT_DISABLED";
            case DELETED -> "ACCOUNT_DELETED";
            case PENDING -> throw new IllegalStateException("PENDING transition was rejected earlier");
        };
        repository.audit(changed.userId(), owner.userId(), "USER", auditAction,
                null, null, target.status(), changed.status());
        return IdentityViews.Profile.from(changed);
    }

    @Transactional
    public void grantRole(AuthenticatedIdentity actor, UUID targetId, String roleCode, String approvalReference) {
        UserProfile owner = requireOwner(actor);
        UserProfile target = requireProfile(targetId);
        validateRoleGrant(target, roleCode, approvalReference);
        if (repository.grantRole(targetId, roleCode, owner.userId()) == 1) {
            repository.enqueueProjection(targetId, "GRANT_ROLE", roleCode);
            repository.audit(targetId, owner.userId(), "USER", "ROLE_GRANTED", roleCode,
                    approvalReference, null, null);
        }
    }

    @Transactional
    public void revokeRole(AuthenticatedIdentity actor, UUID targetId, String roleCode) {
        UserProfile owner = requireOwner(actor);
        UserProfile target = requireProfile(targetId);
        validateRoleCode(roleCode);
        if (roleCode.equals("OWNER") && target.status() == AccountStatus.ACTIVE
                && repository.hasRole(targetId, roleCode) && repository.activeOwnerCount() <= 1) {
            throw conflict("LAST_OWNER_PROTECTED", "The last active OWNER role cannot be revoked");
        }
        if (repository.revokeRole(targetId, roleCode, owner.userId()) == 1) {
            repository.enqueueProjection(targetId, "REVOKE_ROLE", roleCode);
            repository.audit(targetId, owner.userId(), "USER", "ROLE_REVOKED", roleCode,
                    null, null, null);
        }
    }

    @Transactional
    public List<ProjectionWork> claimProjectionWork(int batchSize) {
        UUID lockToken = UUID.randomUUID();
        return repository.claimProjectionWork(batchSize, lockToken, java.time.Duration.ofMinutes(2));
    }

    @Transactional(readOnly = true)
    public ProjectionTarget projectionTarget(UUID userId) {
        UserProfile profile = requireProfile(userId);
        Set<String> desiredRoles = profile.status() == AccountStatus.ACTIVE
                ? repository.activeRoles(profile.userId()) : Set.of();
        return new ProjectionTarget(profile.subject(), profile.status() == AccountStatus.ACTIVE, desiredRoles);
    }

    @Transactional
    public void completeProjection(ProjectionWork work) {
        repository.completeProjection(work.outboxId(), work.lockToken());
    }

    @Transactional
    public void retryProjection(ProjectionWork work, RuntimeException exception) {
        repository.retryProjection(work, safeErrorCode(exception));
    }

    @Transactional(readOnly = true)
    public List<UserProfile> profilesForReconciliation(UUID afterUserId, int batchSize) {
        return repository.profilesForReconciliation(afterUserId, batchSize);
    }

    @Transactional(readOnly = true)
    public IdentityViews.ProjectionStatus projectionStatus(AuthenticatedIdentity actor) {
        requireOwner(actor);
        ProjectionSummary summary = repository.projectionSummary();
        return new IdentityViews.ProjectionStatus(summary.pendingCount(), summary.retryingCount(), summary.oldestPendingAt());
    }

    @Transactional
    public void enqueueCurrentStateProjection(UUID userId) {
        requireProfile(userId);
        repository.enqueueCurrentStateProjection(userId);
    }

    private void validateRoleGrant(UserProfile target, String roleCode, String approvalReference) {
        validateRoleCode(roleCode);
        if (target.status() != AccountStatus.ACTIVE) {
            throw conflict("ACCOUNT_NOT_ACTIVE", "Roles can only be changed for active accounts");
        }
        if ((roleCode.equals("OWNER") || roleCode.equals("ADMIN"))
                && (approvalReference == null || approvalReference.isBlank())) {
            throw new IdentityException(HttpStatus.BAD_REQUEST, "APPROVAL_REFERENCE_REQUIRED",
                    "An approval reference is required for OWNER and ADMIN role changes");
        }
    }

    private void validateRoleCode(String roleCode) {
        if (!SUPPORTED_ROLES.contains(roleCode)) {
            throw new IdentityException(HttpStatus.BAD_REQUEST, "UNKNOWN_APPLICATION_ROLE", "The requested application role is not defined");
        }
    }

    public record ProjectionTarget(String subject, boolean enabled, Set<String> roles) {
    }

    private UserProfile requireActiveProfile(AuthenticatedIdentity identity) {
        UserProfile profile = repository.findByIdentity(identity.issuer(), identity.subject())
                .orElseThrow(() -> new IdentityException(HttpStatus.FORBIDDEN, "IDENTITY_NOT_PROVISIONED",
                        "An operator must provision this Keycloak identity before application access"));
        if (profile.status() != AccountStatus.ACTIVE) {
            throw new IdentityException(HttpStatus.FORBIDDEN, "ACCOUNT_NOT_ACTIVE", "The application account is not active");
        }
        return profile;
    }

    private UserProfile requireOwner(AuthenticatedIdentity actor) {
        UserProfile profile = requireActiveProfile(actor);
        if (!repository.hasRole(profile.userId(), "OWNER")) {
            throw new IdentityException(HttpStatus.FORBIDDEN, "OWNER_ROLE_REQUIRED", "An active OWNER role is required");
        }
        return profile;
    }

    private UserProfile requireProfile(UUID userId) {
        return repository.findById(userId)
                .orElseThrow(() -> new IdentityException(HttpStatus.NOT_FOUND, "APPLICATION_USER_NOT_FOUND", "Application user was not found"));
    }

    private KeycloakUser requireEnabledKeycloakUser(String subject) {
        KeycloakUser external = keycloak.findUser(subject)
                .orElseThrow(() -> new IdentityException(HttpStatus.NOT_FOUND, "KEYCLOAK_USER_NOT_FOUND", "Keycloak user was not found"));
        if (!external.enabled()) {
            throw conflict("KEYCLOAK_USER_DISABLED", "A disabled Keycloak identity cannot be provisioned or bootstrapped");
        }
        return external;
    }

    private static IdentityException conflict(String code, String message) {
        return new IdentityException(HttpStatus.CONFLICT, code, message);
    }

    private static String safeErrorCode(RuntimeException exception) {
        String className = exception.getClass().getSimpleName();
        return className.length() <= 64 ? className : "PROJECTION_ERROR";
    }
}
