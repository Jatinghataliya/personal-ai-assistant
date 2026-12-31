package com.personalassistant.identity.api;

import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.security.AuthenticatedIdentity;
import com.personalassistant.identity.security.IdentitySecurityProperties;
import com.personalassistant.identity.service.IdentityApplicationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/identity")
public class IdentityController {
    private final IdentityApplicationService identityService;
    private final IdentitySecurityProperties securityProperties;

    public IdentityController(IdentityApplicationService identityService,
                              IdentitySecurityProperties securityProperties) {
        this.identityService = identityService;
        this.securityProperties = securityProperties;
    }

    @GetMapping("/me")
    public IdentityViews.Profile currentProfile(JwtAuthenticationToken authentication) {
        return identityService.currentProfile(AuthenticatedIdentity.from(authentication));
    }

    @PatchMapping("/me")
    public IdentityViews.Profile updateCurrentProfile(JwtAuthenticationToken authentication,
                                                      @Valid @RequestBody ProfileUpdateRequest request) {
        return identityService.updateCurrentProfile(AuthenticatedIdentity.from(authentication),
                request.email(), request.displayName());
    }

    @GetMapping("/me/authorization")
    public IdentityViews.Authorization currentAuthorization(JwtAuthenticationToken authentication) {
        return identityService.currentAuthorization(AuthenticatedIdentity.from(authentication));
    }

    @GetMapping("/projection-status")
    public IdentityViews.ProjectionStatus projectionStatus(JwtAuthenticationToken authentication) {
        return identityService.projectionStatus(AuthenticatedIdentity.from(authentication));
    }

    @PostMapping("/bootstrap/owner")
    @ResponseStatus(HttpStatus.CREATED)
    public IdentityViews.BootstrapResult bootstrapOwner(
            @RequestHeader(name = "X-Identity-Bootstrap-Token", required = false) String suppliedToken,
            @Valid @RequestBody SubjectRequest request) {
        verifyBootstrapToken(suppliedToken);
        return identityService.bootstrapOwner(securityProperties.issuerUri(), request.subject());
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    public IdentityViews.Profile provisionUser(JwtAuthenticationToken authentication,
                                               @Valid @RequestBody SubjectRequest request) {
        return identityService.provisionUser(AuthenticatedIdentity.from(authentication), request.subject());
    }

    @GetMapping("/users/{userId}")
    public IdentityViews.Profile userProfile(JwtAuthenticationToken authentication, @PathVariable UUID userId) {
        return identityService.userProfile(AuthenticatedIdentity.from(authentication), userId);
    }

    @PatchMapping("/users/{userId}/status")
    public IdentityViews.Profile changeStatus(JwtAuthenticationToken authentication,
                                              @PathVariable UUID userId,
                                              @Valid @RequestBody StatusChangeRequest request) {
        return identityService.changeStatus(AuthenticatedIdentity.from(authentication), userId, request.status());
    }

    @PutMapping("/users/{userId}/roles/{roleCode}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void grantRole(JwtAuthenticationToken authentication,
                          @PathVariable UUID userId,
                          @PathVariable String roleCode,
                          @Valid @RequestBody RoleChangeRequest request) {
        identityService.grantRole(AuthenticatedIdentity.from(authentication), userId,
                roleCode, request.approvalReference());
    }

    @DeleteMapping("/users/{userId}/roles/{roleCode}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeRole(JwtAuthenticationToken authentication,
                           @PathVariable UUID userId,
                           @PathVariable String roleCode) {
        identityService.revokeRole(AuthenticatedIdentity.from(authentication), userId,
                roleCode);
    }

    private void verifyBootstrapToken(String suppliedToken) {
        String expected = securityProperties.bootstrapToken();
        if (expected == null || expected.isBlank() || suppliedToken == null
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                suppliedToken.getBytes(StandardCharsets.UTF_8))) {
            throw new IdentityException(HttpStatus.FORBIDDEN, "BOOTSTRAP_AUTHENTICATION_FAILED",
                    "The controlled bootstrap credential is not valid");
        }
    }

    public record SubjectRequest(@NotBlank @Size(max = 255) String subject) {
    }

    public record ProfileUpdateRequest(@jakarta.validation.constraints.Email @Size(max = 320) String email,
                                       @Size(max = 200) String displayName) {
    }

    public record StatusChangeRequest(AccountStatus status) {
    }

    public record RoleChangeRequest(@Size(max = 200) String approvalReference) {
    }
}
