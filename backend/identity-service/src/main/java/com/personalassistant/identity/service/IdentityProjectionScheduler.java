package com.personalassistant.identity.service;

import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.domain.UserProfile;
import com.personalassistant.identity.keycloak.KeycloakIdentityAdmin;
import com.personalassistant.identity.persistence.IdentityRepository;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
public class IdentityProjectionScheduler {
    private static final Logger LOGGER = LoggerFactory.getLogger(IdentityProjectionScheduler.class);

    private final IdentityApplicationService identityService;
    private final IdentityRepository repository;
    private final KeycloakIdentityAdmin keycloak;
    private final int batchSize;

    public IdentityProjectionScheduler(IdentityApplicationService identityService,
                                       IdentityRepository repository,
                                       KeycloakIdentityAdmin keycloak,
                                       @Value("${identity.keycloak.projection-batch-size:100}") int batchSize) {
        this.identityService = identityService;
        this.repository = repository;
        this.keycloak = keycloak;
        this.batchSize = Math.max(1, Math.min(500, batchSize));
    }

    @Scheduled(fixedDelayString = "${identity.keycloak.projection-poll-interval:PT5S}")
    public void processPendingProjection() {
        var workItems = identityService.claimProjectionWork(batchSize);
        for (var work : workItems) {
            try {
                var target = identityService.projectionTarget(work.userId());
                keycloak.setUserEnabled(target.subject(), target.enabled());
                keycloak.reconcileApplicationRoles(target.subject(), target.roles());
                identityService.completeProjection(work);
            } catch (RuntimeException exception) {
                identityService.retryProjection(work, exception);
            }
        }
        if (!workItems.isEmpty()) {
            LOGGER.info("Processed {} Keycloak projection work item(s)", workItems.size());
        }
    }

    @Scheduled(fixedDelayString = "${identity.keycloak.reconciliation-interval:PT1M}")
    public void reconcileApplicationState() {
        UUID cursor = null;
        while (true) {
            var profiles = identityService.profilesForReconciliation(cursor, batchSize);
            if (profiles.isEmpty()) {
                return;
            }
            for (UserProfile profile : profiles) {
                try {
                    boolean active = profile.status() == AccountStatus.ACTIVE;
                    Set<String> desiredRoles = active ? repository.activeRoles(profile.userId()) : Set.of();
                    keycloak.setUserEnabled(profile.subject(), active);
                    keycloak.reconcileApplicationRoles(profile.subject(), desiredRoles);
                } catch (RuntimeException exception) {
                    LOGGER.warn("Keycloak reconciliation failed for application user {}; retry will occur later ({})",
                            profile.userId(), exception.getClass().getSimpleName());
                    identityService.enqueueCurrentStateProjection(profile.userId());
                }
                cursor = profile.userId();
            }
            if (profiles.size() < batchSize) {
                return;
            }
        }
    }
}
