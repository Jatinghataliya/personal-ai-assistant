package com.personalassistant.communication.persistence;

import com.personalassistant.communication.api.CommunicationException;
import com.personalassistant.communication.domain.Conversation;
import com.personalassistant.communication.domain.Message;
import com.personalassistant.communication.domain.TurnClaim;
import com.personalassistant.communication.domain.TurnReservation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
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

    public TurnReservation reserveTurn(UUID userId, UUID conversationId, UUID idempotencyKey,
                                       String content) {
        lockConversation(userId, conversationId);
        jdbc.sql("""
                        UPDATE communication.conversation_turn
                        SET status = 'READY', claim_token = NULL, lease_until = NULL, updated_at = clock_timestamp()
                        WHERE conversation_id = :conversationId AND user_id = :userId
                          AND status = 'PROCESSING' AND lease_until < clock_timestamp()
                        """)
                .param("conversationId", conversationId).param("userId", userId).update();
        String requestHash = hash(content);
        var existing = turn(userId, conversationId, idempotencyKey);
        if (existing.isPresent()) {
            TurnState state = existing.get();
            if (!state.requestHash().equals(requestHash)) {
                throw conflict("IDEMPOTENCY_CONFLICT", "The idempotency key was already used with different content");
            }
            return reservation(state, conversationId, userId, idempotencyKey);
        }
        boolean anotherTurn = jdbc.sql("""
                        SELECT EXISTS(SELECT 1 FROM communication.conversation_turn
                        WHERE conversation_id = :conversationId AND user_id = :userId
                          AND status IN ('READY', 'PROCESSING'))
                        """)
                .param("conversationId", conversationId).param("userId", userId)
                .query(Boolean.class).single();
        if (anotherTurn) throw conflict("TURN_IN_PROGRESS", "A turn is already being processed for this conversation");

        Message userMessage = insertMessage(userId, conversationId, idempotencyKey, "USER", content);
        UUID turnId = jdbc.sql("""
                        INSERT INTO communication.conversation_turn
                            (conversation_id, user_id, idempotency_key, request_hash)
                        VALUES (:conversationId, :userId, :idempotencyKey, :requestHash)
                        RETURNING turn_id
                        """)
                .param("conversationId", conversationId).param("userId", userId)
                .param("idempotencyKey", idempotencyKey).param("requestHash", requestHash)
                .query(UUID.class).single();
        updateConversationAfterMessage(userId, conversationId);
        return new TurnReservation(turnId, "READY", userMessage, null);
    }

    public TurnClaim claimTurn(UUID turnId, Duration lease) {
        TurnState state = lockTurn(turnId);
        UUID conversationId = state.conversationId();
        UUID userId = state.userId();
        if (state.status().equals("COMPLETED")) {
            return new TurnClaim(turnId, "COMPLETED", null,
                    messageByCorrelation(userId, conversationId, state.idempotencyKey(), "USER"),
                    messageByCorrelation(userId, conversationId, state.idempotencyKey(), "ASSISTANT"));
        }
        if (state.status().equals("PROCESSING") && state.leaseUntil().isAfter(Instant.now())) {
            throw conflict("TURN_IN_PROGRESS", "This turn is already being processed");
        }
        UUID claimToken = UUID.randomUUID();
        jdbc.sql("""
                        UPDATE communication.conversation_turn
                        SET status = 'PROCESSING', claim_token = :claimToken,
                            lease_until = clock_timestamp() + (:leaseSeconds * interval '1 second'),
                            updated_at = clock_timestamp()
                        WHERE turn_id = :turnId
                        """)
                .param("claimToken", claimToken).param("leaseSeconds", lease.toSeconds())
                .param("turnId", turnId).update();
        return new TurnClaim(turnId, "PROCESSING", claimToken,
                messageByCorrelation(userId, conversationId, state.idempotencyKey(), "USER"), null);
    }

    public Message completeTurn(UUID turnId, UUID claimToken, String content) {
        TurnOwner owner = jdbc.sql("SELECT conversation_id, user_id FROM communication.conversation_turn WHERE turn_id = :turnId")
                .param("turnId", turnId).query((rs, row) -> new TurnOwner(rs.getObject("conversation_id", UUID.class),
                        rs.getObject("user_id", UUID.class))).optional().orElseThrow(ConversationRepository::notFound);
        lockConversation(owner.userId(), owner.conversationId());
        TurnState state = lockTurn(turnId);
        if (state.status().equals("COMPLETED")) {
            return messageByCorrelation(state.userId(), state.conversationId(), state.idempotencyKey(), "ASSISTANT");
        }
        if (!state.status().equals("PROCESSING") || !claimToken.equals(state.claimToken())
                || !state.leaseUntil().isAfter(Instant.now())) {
            throw conflict("TURN_CLAIM_EXPIRED", "The turn claim is no longer valid");
        }
        Message assistant = insertMessage(state.userId(), state.conversationId(), state.idempotencyKey(),
                "ASSISTANT", content);
        updateConversationAfterMessage(state.userId(), state.conversationId());
        jdbc.sql("""
                        UPDATE communication.conversation_turn
                        SET status = 'COMPLETED', claim_token = NULL, lease_until = NULL,
                            updated_at = clock_timestamp()
                        WHERE turn_id = :turnId AND status = 'PROCESSING' AND claim_token = :claimToken
                        """)
                .param("turnId", turnId).param("claimToken", claimToken).update();
        return assistant;
    }

    public void releaseTurn(UUID turnId, UUID claimToken) {
        jdbc.sql("""
                        UPDATE communication.conversation_turn
                        SET status = 'READY', claim_token = NULL, lease_until = NULL, updated_at = clock_timestamp()
                        WHERE turn_id = :turnId AND status = 'PROCESSING' AND claim_token = :claimToken
                        """)
                .param("turnId", turnId).param("claimToken", claimToken).update();
    }

    public List<Message> recentContext(UUID userId, UUID conversationId, int limit) {
        requireExists(userId, conversationId);
        return jdbc.sql("""
                        SELECT message_id, conversation_id, sequence_number, role, content, created_at
                        FROM (
                          SELECT message_id, conversation_id, sequence_number, role, content, created_at
                          FROM communication.message
                          WHERE user_id = :userId AND conversation_id = :conversationId
                          ORDER BY sequence_number DESC, message_id DESC
                          LIMIT :limit
                        ) recent
                        ORDER BY sequence_number ASC, message_id ASC
                        """)
                .param("userId", userId).param("conversationId", conversationId).param("limit", limit)
                .query(MESSAGE_MAPPER).list();
    }

    private TurnReservation reservation(TurnState state, UUID conversationId, UUID userId, UUID idempotencyKey) {
        Message user = messageByCorrelation(userId, conversationId, idempotencyKey, "USER");
        Message assistant = state.status().equals("COMPLETED")
                ? messageByCorrelation(userId, conversationId, idempotencyKey, "ASSISTANT") : null;
        return new TurnReservation(state.turnId(), state.status(), user, assistant);
    }

    private java.util.Optional<TurnState> turn(UUID userId, UUID conversationId, UUID idempotencyKey) {
        return jdbc.sql("""
                        SELECT turn_id, conversation_id, user_id, idempotency_key, request_hash,
                               status, claim_token, lease_until
                        FROM communication.conversation_turn
                        WHERE user_id = :userId AND conversation_id = :conversationId AND idempotency_key = :idempotencyKey
                        FOR UPDATE
                        """)
                .param("userId", userId).param("conversationId", conversationId).param("idempotencyKey", idempotencyKey)
                .query((rs, row) -> turnState(rs)).optional();
    }

    private TurnState lockTurn(UUID turnId) {
        return jdbc.sql("""
                        SELECT turn_id, conversation_id, user_id, idempotency_key, request_hash,
                               status, claim_token, lease_until
                        FROM communication.conversation_turn WHERE turn_id = :turnId FOR UPDATE
                        """)
                .param("turnId", turnId).query((rs, row) -> turnState(rs)).optional()
                .orElseThrow(ConversationRepository::notFound);
    }

    private static TurnState turnState(ResultSet rs) throws SQLException {
        OffsetDateTime lease = rs.getObject("lease_until", OffsetDateTime.class);
        return new TurnState(rs.getObject("turn_id", UUID.class), rs.getObject("conversation_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getObject("idempotency_key", UUID.class),
                rs.getString("request_hash").trim(), rs.getString("status"),
                rs.getObject("claim_token", UUID.class), lease == null ? null : lease.toInstant());
    }

    private Message messageByCorrelation(UUID userId, UUID conversationId, UUID correlationId, String role) {
        return jdbc.sql("""
                        SELECT message_id, conversation_id, sequence_number, role, content, created_at
                        FROM communication.message WHERE user_id = :userId AND conversation_id = :conversationId
                          AND correlation_id = :correlationId AND role = :role
                        """)
                .param("userId", userId).param("conversationId", conversationId)
                .param("correlationId", correlationId).param("role", role)
                .query(MESSAGE_MAPPER).single();
    }

    private Message insertMessage(UUID userId, UUID conversationId, UUID correlationId, String role, String content) {
        Long sequence = jdbc.sql("SELECT COALESCE(MAX(sequence_number), 0) + 1 FROM communication.message WHERE conversation_id = :conversationId")
                .param("conversationId", conversationId).query(Long.class).single();
        return jdbc.sql("""
                        INSERT INTO communication.message (conversation_id, user_id, sequence_number, role, content, correlation_id)
                        VALUES (:conversationId, :userId, :sequence, :role, :content, :correlationId)
                        RETURNING message_id, conversation_id, sequence_number, role, content, created_at
                        """)
                .param("conversationId", conversationId).param("userId", userId).param("sequence", sequence)
                .param("role", role).param("content", content).param("correlationId", correlationId)
                .query(MESSAGE_MAPPER).single();
    }

    private void updateConversationAfterMessage(UUID userId, UUID conversationId) {
        jdbc.sql("""
                        UPDATE communication.conversation
                        SET updated_at = clock_timestamp(), last_message_at = clock_timestamp(), version = version + 1
                        WHERE user_id = :userId AND conversation_id = :conversationId
                        """)
                .param("userId", userId).param("conversationId", conversationId).update();
    }

    private void lockConversation(UUID userId, UUID conversationId) {
        jdbc.sql("""
                        SELECT conversation_id FROM communication.conversation
                        WHERE user_id = :userId AND conversation_id = :conversationId AND state = 'ACTIVE' FOR UPDATE
                        """)
                .param("userId", userId).param("conversationId", conversationId)
                .query(UUID.class).optional().orElseThrow(ConversationRepository::notFound);
    }

    private static String hash(String content) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static com.personalassistant.communication.api.CommunicationException conflict(String code, String detail) {
        return new com.personalassistant.communication.api.CommunicationException(HttpStatus.CONFLICT, code, detail);
    }

    private record TurnState(UUID turnId, UUID conversationId, UUID userId, UUID idempotencyKey,
                             String requestHash, String status, UUID claimToken, Instant leaseUntil) { }
    private record TurnOwner(UUID conversationId, UUID userId) { }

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
