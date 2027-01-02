CREATE TABLE communication.conversation_turn (
    turn_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    conversation_id UUID NOT NULL,
    user_id UUID NOT NULL,
    idempotency_key UUID NOT NULL,
    request_hash CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'READY',
    claim_token UUID,
    lease_until TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_conversation_turn_idempotency UNIQUE (conversation_id, user_id, idempotency_key),
    CONSTRAINT fk_conversation_turn_owner FOREIGN KEY (conversation_id, user_id)
        REFERENCES communication.conversation (conversation_id, user_id) ON DELETE CASCADE,
    CONSTRAINT ck_conversation_turn_status CHECK (status IN ('READY', 'PROCESSING', 'COMPLETED')),
    CONSTRAINT ck_conversation_turn_claim CHECK (
        (status = 'PROCESSING' AND claim_token IS NOT NULL AND lease_until IS NOT NULL)
        OR (status <> 'PROCESSING' AND claim_token IS NULL AND lease_until IS NULL)
    )
);

CREATE UNIQUE INDEX uq_conversation_turn_active_conversation
    ON communication.conversation_turn (conversation_id)
    WHERE status IN ('READY', 'PROCESSING');

CREATE INDEX ix_conversation_turn_owner_updated
    ON communication.conversation_turn (user_id, conversation_id, updated_at DESC);

CREATE UNIQUE INDEX uq_message_turn_role
    ON communication.message (conversation_id, user_id, correlation_id, role)
    WHERE correlation_id IS NOT NULL;

REVOKE ALL PRIVILEGES ON TABLE communication.conversation_turn FROM communication_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE communication.conversation_turn TO communication_runtime;
