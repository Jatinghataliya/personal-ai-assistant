package com.personalassistant.communication.persistence;

import com.personalassistant.communication.api.CommunicationException;
import com.personalassistant.communication.domain.Conversation;
import com.personalassistant.communication.domain.Message;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ConversationRepository {
    private static final RowMapper<Conversation> CONVERSATION_MAPPER = (rs, row) -> conversation(rs);
    private static final RowMapper<Message> MESSAGE_MAPPER = (rs, row) -> message(rs);
    private final JdbcClient jdbc;

    public ConversationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Conversation create(UUID userId, String title) {
        return jdbc.sql("""
                        INSERT INTO communication.conversation (user_id, title)
                        VALUES (:userId, :title)
                        RETURNING conversation_id, title, state, created_at, updated_at, 0::bigint AS message_count
                        """)
                .param("userId", userId)
                .param("title", title.trim())
                .query(CONVERSATION_MAPPER).single();
    }

    public List<Conversation> list(UUID userId, int limit, long offset) {
        return jdbc.sql("""
                        SELECT c.conversation_id, c.title, c.state, c.created_at, c.updated_at,
                               count(m.message_id) AS message_count
                        FROM communication.conversation c
                        LEFT JOIN communication.message m
                          ON m.conversation_id = c.conversation_id AND m.user_id = c.user_id
                        WHERE c.user_id = :userId AND c.state = 'ACTIVE'
                        GROUP BY c.conversation_id
                        ORDER BY c.updated_at DESC, c.conversation_id DESC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("userId", userId).param("limit", limit).param("offset", offset)
                .query(CONVERSATION_MAPPER).list();
    }

    public long count(UUID userId) {
        return jdbc.sql("SELECT count(*) FROM communication.conversation WHERE user_id = :userId AND state = 'ACTIVE'")
                .param("userId", userId).query(Long.class).single();
    }

    public Optional<Conversation> find(UUID userId, UUID conversationId) {
        return jdbc.sql("""
                        SELECT c.conversation_id, c.title, c.state, c.created_at, c.updated_at,
                               count(m.message_id) AS message_count
                        FROM communication.conversation c
                        LEFT JOIN communication.message m
                          ON m.conversation_id = c.conversation_id AND m.user_id = c.user_id
                        WHERE c.user_id = :userId AND c.conversation_id = :conversationId AND c.state = 'ACTIVE'
                        GROUP BY c.conversation_id
                        """)
                .param("userId", userId).param("conversationId", conversationId)
                .query(CONVERSATION_MAPPER).optional();
    }

    public Conversation rename(UUID userId, UUID conversationId, String title) {
        Optional<Conversation> changed = jdbc.sql("""
                        UPDATE communication.conversation
                        SET title = :title, updated_at = clock_timestamp(), version = version + 1
                        WHERE user_id = :userId AND conversation_id = :conversationId AND state = 'ACTIVE'
                        RETURNING conversation_id, title, state, created_at, updated_at, 0::bigint AS message_count
                        """)
                .param("title", title.trim()).param("userId", userId).param("conversationId", conversationId)
                .query(CONVERSATION_MAPPER).optional();
        Conversation conversation = changed.orElseThrow(ConversationRepository::notFound);
        return find(userId, conversation.conversationId()).orElseThrow(ConversationRepository::notFound);
    }

    public void delete(UUID userId, UUID conversationId) {
        int deleted = jdbc.sql("DELETE FROM communication.conversation WHERE user_id = :userId AND conversation_id = :conversationId AND state = 'ACTIVE'")
                .param("userId", userId).param("conversationId", conversationId).update();
        if (deleted == 0) throw notFound();
    }

    public Message createUserMessage(UUID userId, UUID conversationId, String content) {
        jdbc.sql("""
                        SELECT conversation_id FROM communication.conversation
                        WHERE user_id = :userId AND conversation_id = :conversationId AND state = 'ACTIVE'
                        FOR UPDATE
                        """)
                .param("userId", userId).param("conversationId", conversationId)
                .query(UUID.class).optional().orElseThrow(ConversationRepository::notFound);

        Long sequence = jdbc.sql("SELECT COALESCE(MAX(sequence_number), 0) + 1 FROM communication.message WHERE conversation_id = :conversationId")
                .param("conversationId", conversationId).query(Long.class).single();
        Message created = jdbc.sql("""
                        INSERT INTO communication.message (conversation_id, user_id, sequence_number, role, content)
                        VALUES (:conversationId, :userId, :sequence, 'USER', :content)
                        RETURNING message_id, conversation_id, sequence_number, role, content, created_at
                        """)
                .param("conversationId", conversationId).param("userId", userId)
                .param("sequence", sequence).param("content", content)
                .query(MESSAGE_MAPPER).single();
        jdbc.sql("""
                        UPDATE communication.conversation
                        SET updated_at = clock_timestamp(), last_message_at = clock_timestamp(), version = version + 1
                        WHERE user_id = :userId AND conversation_id = :conversationId
                        """)
                .param("userId", userId)
                .param("conversationId", conversationId).update();
        return created;
    }

    public List<Message> messages(UUID userId, UUID conversationId, int limit, long offset) {
        requireExists(userId, conversationId);
        return jdbc.sql("""
                        SELECT message_id, conversation_id, sequence_number, role, content, created_at
                        FROM communication.message
                        WHERE user_id = :userId AND conversation_id = :conversationId
                        ORDER BY sequence_number ASC, message_id ASC
                        LIMIT :limit OFFSET :offset
                        """)
                .param("userId", userId).param("conversationId", conversationId)
                .param("limit", limit).param("offset", offset)
                .query(MESSAGE_MAPPER).list();
    }

    public long messageCount(UUID userId, UUID conversationId) {
        requireExists(userId, conversationId);
        return jdbc.sql("SELECT count(*) FROM communication.message WHERE user_id = :userId AND conversation_id = :conversationId")
                .param("userId", userId).param("conversationId", conversationId).query(Long.class).single();
    }

    private void requireExists(UUID userId, UUID conversationId) {
        if (find(userId, conversationId).isEmpty()) throw notFound();
    }

    private static Conversation conversation(ResultSet rs) throws SQLException {
        return new Conversation(rs.getObject("conversation_id", UUID.class), rs.getString("title"),
                rs.getString("state"), instant(rs, "created_at"), instant(rs, "updated_at"),
                rs.getLong("message_count"));
    }

    private static Message message(ResultSet rs) throws SQLException {
        return new Message(rs.getObject("message_id", UUID.class), rs.getObject("conversation_id", UUID.class),
                rs.getLong("sequence_number"), rs.getString("role"), rs.getString("content"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static CommunicationException notFound() {
        return new CommunicationException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND",
                "The requested conversation was not found");
    }
}
