ALTER TABLE conversation
    ADD CONSTRAINT ck_conversation_title_nonempty
        CHECK (length(btrim(title)) BETWEEN 1 AND 200);

ALTER TABLE message
    ADD CONSTRAINT ck_message_content_max_length
        CHECK (length(content) <= 16000);
