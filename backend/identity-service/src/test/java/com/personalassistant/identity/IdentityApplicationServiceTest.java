package com.personalassistant.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personalassistant.identity.api.IdentityException;
import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.domain.UserProfile;
import com.personalassistant.identity.keycloak.KeycloakIdentityAdmin;
import com.personalassistant.identity.keycloak.KeycloakUser;
import com.personalassistant.identity.persistence.IdentityRepository;
import com.personalassistant.identity.security.AuthenticatedIdentity;
import com.personalassistant.identity.service.IdentityApplicationService;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class IdentityApplicationServiceTest {
    private static final String ISSUER = "http://localhost:8180/realms/personal-assistant-local";
    private static final String SUBJECT = "keycloak-subject-123";

    @Mock
    private IdentityRepository repository;
    @Mock
    private KeycloakIdentityAdmin keycloak;

    private IdentityApplicationService service;
    private UserProfile owner;

    @BeforeEach
    void setUp() {
        service = new IdentityApplicationService(repository, keycloak);
        owner = profile(UUID.randomUUID(), ISSUER, SUBJECT, AccountStatus.ACTIVE);
    }

    @Test
    void explicitBootstrapCreatesTheProfileAndGrantsOwnerOnlyAfterOperatorRequest() {
        when(repository.hasActiveOwner()).thenReturn(false);
        when(keycloak.findUser(SUBJECT)).thenReturn(Optional.of(new KeycloakUser(SUBJECT, true, "owner@example.test", "Local", "Owner")));
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        when(repository.provision(ISSUER, SUBJECT, "owner@example.test", "Local Owner")).thenReturn(owner);
        when(repository.grantRole(owner.userId(), "OWNER", null)).thenReturn(1);

        var result = service.bootstrapOwner(ISSUER, SUBJECT);

        assertEquals("OWNER", result.grantedRole());
        verify(repository).enqueueProjection(owner.userId(), "GRANT_ROLE", "OWNER");
        verify(repository).audit(owner.userId(), null, "BOOTSTRAP_OPERATOR", "OWNER_BOOTSTRAPPED",
                "OWNER", "LOCAL_BOOTSTRAP", null, null);
    }

    @Test
    void aDisabledAccountIsImmediatelyReportedWithNoEffectiveRoles() {
        UserProfile disabled = profile(owner.userId(), ISSUER, SUBJECT, AccountStatus.DISABLED);
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.of(disabled));

        var authorization = service.currentAuthorization(new AuthenticatedIdentity(ISSUER, SUBJECT));

        assertEquals("DISABLED", authorization.status());
        assertEquals(Set.of(), authorization.roles());
        verify(repository, never()).activeRoles(owner.userId());
    }

    @Test
    void firstLoginDoesNotCreateAnApplicationProfile() {
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.empty());

        IdentityException exception = assertThrows(IdentityException.class,
                () -> service.currentProfile(new AuthenticatedIdentity(ISSUER, SUBJECT)));

        assertEquals("IDENTITY_NOT_PROVISIONED", exception.code());
        verify(repository, never()).provision(any(), any(), any(), any());
    }

    @Test
    void lastActiveOwnerCannotBeDisabled() {
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.of(owner));
        when(repository.findById(owner.userId())).thenReturn(Optional.of(owner));
        when(repository.hasRole(owner.userId(), "OWNER")).thenReturn(true);
        when(repository.activeOwnerCount()).thenReturn(1);

        IdentityException exception = assertThrows(IdentityException.class,
                () -> service.changeStatus(new AuthenticatedIdentity(ISSUER, SUBJECT), owner.userId(), AccountStatus.DISABLED));

        assertEquals("LAST_OWNER_PROTECTED", exception.code());
        verify(repository, never()).updateStatus(eq(owner.userId()), any());
    }

    @Test
    void privilegedRoleGrantRequiresAnApprovalReference() {
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.of(owner));
        when(repository.hasRole(owner.userId(), "OWNER")).thenReturn(true);
        when(repository.findById(owner.userId())).thenReturn(Optional.of(owner));

        IdentityException exception = assertThrows(IdentityException.class,
                () -> service.grantRole(new AuthenticatedIdentity(ISSUER, SUBJECT), owner.userId(), "ADMIN", null));

        assertEquals("APPROVAL_REFERENCE_REQUIRED", exception.code());
        verify(repository, never()).grantRole(any(), any(), any());
    }

    @Test
    void privilegedRoleRevocationDoesNotRequireAnApprovalReference() {
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.of(owner));
        when(repository.hasRole(owner.userId(), "OWNER")).thenReturn(true);
        when(repository.findById(owner.userId())).thenReturn(Optional.of(owner));
        when(repository.revokeRole(owner.userId(), "ADMIN", owner.userId())).thenReturn(1);

        service.revokeRole(new AuthenticatedIdentity(ISSUER, SUBJECT), owner.userId(), "ADMIN");

        verify(repository).enqueueProjection(owner.userId(), "REVOKE_ROLE", "ADMIN");
        verify(repository).audit(owner.userId(), owner.userId(), "USER", "ROLE_REVOKED",
                "ADMIN", null, null, null);
    }

    @Test
    void roleCanBeRevokedFromDisabledAccount() {
        UserProfile disabled = profile(UUID.randomUUID(), ISSUER, "disabled-subject", AccountStatus.DISABLED);
        when(repository.findByIdentity(ISSUER, SUBJECT)).thenReturn(Optional.of(owner));
        when(repository.hasRole(owner.userId(), "OWNER")).thenReturn(true);
        when(repository.findById(disabled.userId())).thenReturn(Optional.of(disabled));
        when(repository.revokeRole(disabled.userId(), "USER", owner.userId())).thenReturn(1);

        service.revokeRole(new AuthenticatedIdentity(ISSUER, SUBJECT), disabled.userId(), "USER");

        verify(repository).enqueueProjection(disabled.userId(), "REVOKE_ROLE", "USER");
    }

    @Test
    void bootstrapCannotLinkToADisabledKeycloakAccount() {
        when(repository.hasActiveOwner()).thenReturn(false);
        when(keycloak.findUser(SUBJECT)).thenReturn(Optional.of(new KeycloakUser(SUBJECT, false, null, null, null)));

        IdentityException exception = assertThrows(IdentityException.class,
                () -> service.bootstrapOwner(ISSUER, SUBJECT));

        assertEquals("KEYCLOAK_USER_DISABLED", exception.code());
        verify(repository, never()).provision(any(), any(), any(), any());
    }

    private static UserProfile profile(UUID id, String issuer, String subject, AccountStatus status) {
        OffsetDateTime now = OffsetDateTime.now();
        return new UserProfile(id, issuer, subject, "user@example.test", "Example User", status, now, now);
    }
}
