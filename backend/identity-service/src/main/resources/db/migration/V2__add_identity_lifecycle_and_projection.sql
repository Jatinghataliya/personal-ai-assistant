INSERT INTO identity.app_role (role_code, description)
VALUES
    ('USER', 'Standard application user'),
    ('OWNER', 'Application owner'),
    ('ADMIN', 'Application administrator')
ON CONFLICT (role_code) DO UPDATE
SET description = EXCLUDED.description;

CREATE TABLE identity.keycloak_projection_outbox (
    outbox_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    operation VARCHAR(24) NOT NULL,
    user_id UUID NOT NULL,
    role_code VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lock_token UUID,
    locked_until TIMESTAMPTZ,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    completed_at TIMESTAMPTZ,
    last_error_code VARCHAR(64),
    CONSTRAINT fk_keycloak_projection_user FOREIGN KEY (user_id)
        REFERENCES identity.user_profile (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_keycloak_projection_role FOREIGN KEY (role_code)
        REFERENCES identity.app_role (role_code) ON DELETE RESTRICT,
    CONSTRAINT ck_keycloak_projection_operation CHECK (operation IN ('GRANT_ROLE', 'REVOKE_ROLE', 'ENABLE_USER', 'DISABLE_USER')),
    CONSTRAINT ck_keycloak_projection_role_payload CHECK (
        (operation IN ('GRANT_ROLE', 'REVOKE_ROLE') AND role_code IS NOT NULL)
        OR (operation IN ('ENABLE_USER', 'DISABLE_USER') AND role_code IS NULL)
    ),
    CONSTRAINT ck_keycloak_projection_attempt_count CHECK (attempt_count >= 0)
);

CREATE INDEX ix_keycloak_projection_pending
    ON identity.keycloak_projection_outbox (next_attempt_at, created_at)
    WHERE completed_at IS NULL;

CREATE TABLE identity.identity_audit_event (
    audit_event_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    target_user_id UUID NOT NULL,
    actor_user_id UUID,
    actor_type VARCHAR(24) NOT NULL,
    action VARCHAR(32) NOT NULL,
    role_code VARCHAR(64),
    approval_reference VARCHAR(200),
    previous_status VARCHAR(16),
    resulting_status VARCHAR(16),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_identity_audit_target FOREIGN KEY (target_user_id)
        REFERENCES identity.user_profile (user_id) ON DELETE RESTRICT,
    CONSTRAINT fk_identity_audit_actor FOREIGN KEY (actor_user_id)
        REFERENCES identity.user_profile (user_id) ON DELETE SET NULL,
    CONSTRAINT fk_identity_audit_role FOREIGN KEY (role_code)
        REFERENCES identity.app_role (role_code) ON DELETE RESTRICT,
    CONSTRAINT ck_identity_audit_actor_type CHECK (actor_type IN ('USER', 'BOOTSTRAP_OPERATOR', 'SYSTEM')),
    CONSTRAINT ck_identity_audit_action CHECK (
        action IN ('USER_PROVISIONED', 'PROFILE_UPDATED', 'ACCOUNT_ENABLED', 'ACCOUNT_DISABLED', 'ACCOUNT_DELETED', 'ROLE_GRANTED', 'ROLE_REVOKED', 'OWNER_BOOTSTRAPPED')
    )
);

CREATE INDEX ix_identity_audit_target_occurred
    ON identity.identity_audit_event (target_user_id, occurred_at DESC);

REVOKE ALL PRIVILEGES ON TABLE identity.identity_flyway_schema_history FROM identity_runtime;
