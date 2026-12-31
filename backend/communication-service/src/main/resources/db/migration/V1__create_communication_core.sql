CREATE TABLE conversation (
    conversation_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL,
    title VARCHAR(200) NOT NULL DEFAULT 'New conversation',
    state VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_message_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_conversation_id_user UNIQUE (conversation_id, user_id),
    CONSTRAINT ck_conversation_state CHECK (state IN ('ACTIVE', 'ARCHIVED', 'DELETED')),
    CONSTRAINT ck_conversation_version CHECK (version >= 0)
);

CREATE INDEX ix_conversation_user_updated
    ON conversation (user_id, updated_at DESC, conversation_id);

CREATE TABLE message (
    message_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    conversation_id UUID NOT NULL,
    user_id UUID NOT NULL,
    sequence_number BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT NOT NULL,
    correlation_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_message_conversation_owner FOREIGN KEY (conversation_id, user_id)
        REFERENCES conversation (conversation_id, user_id) ON DELETE CASCADE,
    CONSTRAINT uq_message_conversation_sequence UNIQUE (conversation_id, sequence_number),
    CONSTRAINT ck_message_sequence_positive CHECK (sequence_number > 0),
    CONSTRAINT ck_message_role CHECK (role IN ('USER', 'ASSISTANT', 'SYSTEM')),
    CONSTRAINT ck_message_content_nonempty CHECK (length(btrim(content)) > 0)
);

CREATE INDEX ix_message_user_conversation_sequence
    ON message (user_id, conversation_id, sequence_number);
CREATE INDEX ix_message_conversation_owner
    ON message (conversation_id, user_id);

REVOKE ALL PRIVILEGES ON TABLE communication.communication_flyway_schema_history FROM communication_runtime;
