package com.personalassistant.identity.persistence;

import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.domain.UserProfile;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class IdentityRepository {
    private final JdbcClient jdbc;

    public IdentityRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserProfile> findByIdentity(String issuer, String subject) {
        return jdbc.sql("""
                        SELECT user_id, keycloak_issuer AS issuer, keycloak_subject AS subject, email, display_name, status, created_at, updated_at
                        FROM identity.user_profile WHERE keycloak_issuer = :issuer AND keycloak_subject = :subject
                        """)
                .param("issuer", issuer).param("subject", subject).query(UserProfile.class).optional();
    }

    public Optional<UserProfile> findById(UUID userId) {
        return jdbc.sql("""
                        SELECT user_id, keycloak_issuer AS issuer, keycloak_subject AS subject, email, display_name, status, created_at, updated_at
                        FROM identity.user_profile WHERE user_id = :userId
                        """)
                .param("userId", userId).query(UserProfile.class).optional();
    }

    public UserProfile provision(String issuer, String subject, String email, String displayName) {
        return jdbc.sql("""
                        INSERT INTO identity.user_profile (keycloak_issuer, keycloak_subject, email, display_name, status)
                        VALUES (:issuer, :subject, :email, :displayName, 'ACTIVE')
                        RETURNING user_id, keycloak_issuer AS issuer, keycloak_subject AS subject, email, display_name, status, created_at, updated_at
                        """)
                .param("issuer", issuer).param("subject", subject).param("email", email)
                .param("displayName", displayName).query(UserProfile.class).single();
    }

    public UserProfile updateProfile(UUID userId, String email, String displayName) {
        return jdbc.sql("""
                        UPDATE identity.user_profile
                        SET email = :email, display_name = :displayName, updated_at = CURRENT_TIMESTAMP
                        WHERE user_id = :userId AND status = 'ACTIVE'
                        RETURNING user_id, keycloak_issuer AS issuer, keycloak_subject AS subject, email, display_name, status, created_at, updated_at
                        """)
                .param("userId", userId).param("email", email).param("displayName", displayName)
                .query(UserProfile.class).single();
    }

    public boolean hasActiveOwner() {
        return jdbc.sql("""
                        SELECT EXISTS (
                            SELECT 1 FROM identity.user_role_assignment a
                            JOIN identity.app_role r ON r.role_code = a.role_code
                            JOIN identity.user_profile p ON p.user_id = a.user_id
                            WHERE r.role_code = 'OWNER' AND a.revoked_at IS NULL AND p.status = 'ACTIVE'
                        )
                        """).query(Boolean.class).single();
    }

    public int activeOwnerCount() {
        return jdbc.sql("""
                        SELECT count(*) FROM identity.user_role_assignment a
                        JOIN identity.user_profile p ON p.user_id = a.user_id
                        WHERE a.role_code = 'OWNER' AND a.revoked_at IS NULL AND p.status = 'ACTIVE'
                        """).query(Integer.class).single();
    }

    public void acquireBootstrapLock() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('personal-assistant-identity-owner-bootstrap'))")
                .query((rs, rowNum) -> rs.getString(1)).single();
    }

    public Set<String> activeRoles(UUID userId) {
        return Set.copyOf(jdbc.sql("""
                        SELECT role_code FROM identity.user_role_assignment
                        WHERE user_id = :userId AND revoked_at IS NULL ORDER BY role_code
                        """)
                .param("userId", userId).query(String.class).list());
    }

    public boolean hasRole(UUID userId, String roleCode) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM identity.user_role_assignment
                                       WHERE user_id = :userId AND role_code = :roleCode AND revoked_at IS NULL)
                        """)
                .param("userId", userId).param("roleCode", roleCode).query(Boolean.class).single();
    }

    public int grantRole(UUID userId, String roleCode, UUID actorUserId) {
        return jdbc.sql("""
                        INSERT INTO identity.user_role_assignment (user_id, role_code, granted_by_user_id)
                        VALUES (:userId, :roleCode, :actorUserId)
                        ON CONFLICT (user_id, role_code) WHERE revoked_at IS NULL DO NOTHING
                        """)
                .param("userId", userId).param("roleCode", roleCode).param("actorUserId", actorUserId).update();
    }

    public int revokeRole(UUID userId, String roleCode, UUID actorUserId) {
        return jdbc.sql("""
                        UPDATE identity.user_role_assignment
                        SET revoked_at = CURRENT_TIMESTAMP, revoked_by_user_id = :actorUserId
                        WHERE user_id = :userId AND role_code = :roleCode AND revoked_at IS NULL
                        """)
                .param("userId", userId).param("roleCode", roleCode).param("actorUserId", actorUserId).update();
    }

    public UserProfile updateStatus(UUID userId, AccountStatus status) {
        return jdbc.sql("""
                        UPDATE identity.user_profile
                        SET status = :status,
                            disabled_at = CASE WHEN :status = 'DISABLED' THEN COALESCE(disabled_at, CURRENT_TIMESTAMP) ELSE NULL END,
                            deleted_at = CASE WHEN :status = 'DELETED' THEN COALESCE(deleted_at, CURRENT_TIMESTAMP) ELSE NULL END,
                            email = CASE WHEN :status = 'DELETED' THEN NULL ELSE email END,
                            display_name = CASE WHEN :status = 'DELETED' THEN NULL ELSE display_name END,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE user_id = :userId
                        RETURNING user_id, keycloak_issuer AS issuer, keycloak_subject AS subject, email, display_name, status, created_at, updated_at
                        """)
                .param("userId", userId).param("status", status.name()).query(UserProfile.class).single();
    }

    public List<ProjectionWork> claimProjectionWork(int limit, UUID lockToken, Duration lockDuration) {
        return jdbc.sql("""
                        WITH candidates AS (
                            SELECT o.outbox_id
                            FROM identity.keycloak_projection_outbox o
                            WHERE o.completed_at IS NULL
                              AND o.next_attempt_at <= CURRENT_TIMESTAMP
                              AND (o.locked_until IS NULL OR o.locked_until < CURRENT_TIMESTAMP)
                              AND NOT EXISTS (
                                  SELECT 1 FROM identity.keycloak_projection_outbox prior
                                  WHERE prior.user_id = o.user_id AND prior.completed_at IS NULL
                                    AND (prior.created_at, prior.outbox_id) < (o.created_at, o.outbox_id)
                              )
                            ORDER BY o.created_at, o.outbox_id
                            FOR UPDATE SKIP LOCKED
                            LIMIT :limit
                        )
                        UPDATE identity.keycloak_projection_outbox o
                        SET lock_token = :lockToken,
                            locked_until = CURRENT_TIMESTAMP + (:lockSeconds * INTERVAL '1 second')
                        FROM candidates c
                        WHERE o.outbox_id = c.outbox_id
                        RETURNING o.outbox_id, o.operation, o.user_id, o.role_code, o.attempt_count
                        """)
                .param("limit", limit).param("lockToken", lockToken).param("lockSeconds", lockDuration.toSeconds())
                .query((rs, rowNum) -> new ProjectionWork(
                        rs.getObject("outbox_id", UUID.class), rs.getString("operation"),
                        rs.getObject("user_id", UUID.class), rs.getString("role_code"),
                        rs.getInt("attempt_count"), lockToken))
                .list();
    }

    public void completeProjection(UUID outboxId, UUID lockToken) {
        jdbc.sql("""
                        UPDATE identity.keycloak_projection_outbox
                        SET completed_at = CURRENT_TIMESTAMP, lock_token = NULL, locked_until = NULL, last_error_code = NULL
                        WHERE outbox_id = :id AND lock_token = :lockToken AND completed_at IS NULL
                        """)
                .param("id", outboxId).param("lockToken", lockToken).update();
    }

    public void retryProjection(ProjectionWork work, String errorCode) {
        long seconds = Math.min(3600, 5L << Math.min(10, work.attemptCount()));
        jdbc.sql("""
                        UPDATE identity.keycloak_projection_outbox
                        SET attempt_count = attempt_count + 1,
                            next_attempt_at = CURRENT_TIMESTAMP + (:delaySeconds * INTERVAL '1 second'),
                            lock_token = NULL, locked_until = NULL, last_error_code = :errorCode
                        WHERE outbox_id = :id AND lock_token = :lockToken AND completed_at IS NULL
                        """)
                .param("delaySeconds", seconds).param("errorCode", errorCode)
                .param("id", work.outboxId()).param("lockToken", work.lockToken()).update();
    }

    public void enqueueProjection(UUID userId, String operation, String roleCode) {
        jdbc.sql("""
                        INSERT INTO identity.keycloak_projection_outbox (operation, user_id, role_code)
                        VALUES (:operation, :userId, :roleCode)
                        """)
                .param("operation", operation).param("userId", userId).param("roleCode", roleCode).update();
    }

    public void enqueueCurrentStateProjection(UUID userId) {
        jdbc.sql("""
                        INSERT INTO identity.keycloak_projection_outbox (operation, user_id)
                        VALUES ('ENABLE_USER', :userId)
                        """).param("userId", userId).update();
    }

    public void audit(UUID targetUserId, UUID actorUserId, String actorType, String action,
                      String roleCode, String approvalReference, AccountStatus previousStatus,
                      AccountStatus resultingStatus) {
        jdbc.sql("""
                        INSERT INTO identity.identity_audit_event
                            (target_user_id, actor_user_id, actor_type, action, role_code, approval_reference, previous_status, resulting_status)
                        VALUES (:target, :actor, :actorType, :action, :roleCode, :approvalReference, :previousStatus, :resultingStatus)
                        """)
                .param("target", targetUserId).param("actor", actorUserId).param("actorType", actorType)
                .param("action", action).param("roleCode", roleCode).param("approvalReference", approvalReference)
                .param("previousStatus", previousStatus == null ? null : previousStatus.name())
                .param("resultingStatus", resultingStatus == null ? null : resultingStatus.name()).update();
    }

    public List<UserProfile> profilesForReconciliation(UUID afterUserId, int limit) {
        String sql = """
                SELECT user_id, keycloak_issuer AS issuer, keycloak_subject AS subject, email, display_name, status, created_at, updated_at
                FROM identity.user_profile
                WHERE (CAST(:afterUserId AS UUID) IS NULL OR user_id > :afterUserId)
                ORDER BY user_id
                LIMIT :limit
                """;
        return jdbc.sql(sql).param("afterUserId", afterUserId).param("limit", limit)
                .query(UserProfile.class).list();
    }

    public ProjectionSummary projectionSummary() {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE completed_at IS NULL) AS pending_count,
                               count(*) FILTER (WHERE completed_at IS NULL AND attempt_count > 0) AS retrying_count,
                               min(created_at) FILTER (WHERE completed_at IS NULL) AS oldest_pending_at
                        FROM identity.keycloak_projection_outbox
                        """)
                .query((rs, rowNum) -> new ProjectionSummary(rs.getLong("pending_count"),
                        rs.getLong("retrying_count"), rs.getObject("oldest_pending_at", java.time.OffsetDateTime.class)))
                .single();
    }

    public record ProjectionWork(UUID outboxId, String operation, UUID userId, String roleCode,
                                 int attemptCount, UUID lockToken) {
    }

    public record ProjectionSummary(long pendingCount, long retryingCount,
                                    java.time.OffsetDateTime oldestPendingAt) {
    }
}
