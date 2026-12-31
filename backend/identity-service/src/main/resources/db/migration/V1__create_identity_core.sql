CREATE TABLE user_profile (
    user_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    keycloak_issuer VARCHAR(512) NOT NULL,
    keycloak_subject VARCHAR(255) NOT NULL,
    email VARCHAR(320),
    display_name VARCHAR(200),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    disabled_at TIMESTAMPTZ,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_user_profile_keycloak_identity UNIQUE (keycloak_issuer, keycloak_subject),
    CONSTRAINT ck_user_profile_status CHECK (status IN ('PENDING', 'ACTIVE', 'DISABLED', 'DELETED')),
    CONSTRAINT ck_user_profile_disabled_at CHECK (status <> 'DISABLED' OR disabled_at IS NOT NULL),
    CONSTRAINT ck_user_profile_deleted_at CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL))
);

CREATE INDEX ix_user_profile_status ON user_profile (status);
CREATE INDEX ix_user_profile_email_lower ON user_profile (lower(email)) WHERE email IS NOT NULL;

CREATE TABLE app_role (
    role_code VARCHAR(64) PRIMARY KEY,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE user_role_assignment (
    assignment_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    role_code VARCHAR(64) NOT NULL,
    granted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    granted_by_user_id UUID,
    revoked_at TIMESTAMPTZ,
    revoked_by_user_id UUID,
    CONSTRAINT fk_user_role_assignment_user FOREIGN KEY (user_id)
        REFERENCES user_profile (user_id) ON DELETE CASCADE,
    CONSTRAINT fk_user_role_assignment_role FOREIGN KEY (role_code)
        REFERENCES app_role (role_code) ON DELETE RESTRICT,
    CONSTRAINT fk_user_role_assignment_grantor FOREIGN KEY (granted_by_user_id)
        REFERENCES user_profile (user_id) ON DELETE SET NULL,
    CONSTRAINT fk_user_role_assignment_revoker FOREIGN KEY (revoked_by_user_id)
        REFERENCES user_profile (user_id) ON DELETE SET NULL,
    CONSTRAINT ck_user_role_assignment_revoked_after_grant CHECK (revoked_at IS NULL OR revoked_at >= granted_at)
);

CREATE UNIQUE INDEX uq_user_role_assignment_active
    ON user_role_assignment (user_id, role_code) WHERE revoked_at IS NULL;
CREATE INDEX ix_user_role_assignment_user_id ON user_role_assignment (user_id);
CREATE INDEX ix_user_role_assignment_role_code ON user_role_assignment (role_code);
CREATE INDEX ix_user_role_assignment_role_active
    ON user_role_assignment (role_code, user_id) WHERE revoked_at IS NULL;

REVOKE ALL PRIVILEGES ON TABLE identity.identity_flyway_schema_history FROM identity_runtime;
