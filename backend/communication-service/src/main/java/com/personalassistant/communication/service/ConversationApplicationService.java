package com.personalassistant.communication.service;

import com.personalassistant.communication.domain.Conversation;
import com.personalassistant.communication.domain.Message;
import com.personalassistant.communication.domain.PageResult;
import com.personalassistant.communication.persistence.ConversationRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConversationApplicationService {
    private final ConversationRepository repository;
    private final MeterRegistry meterRegistry;

    public ConversationApplicationService(ConversationRepository repository, MeterRegistry meterRegistry) {
        this.repository = repository;
        this.meterRegistry = meterRegistry;
    }

    @Transactional
    public Conversation create(UUID userId, String title) {
        Conversation created = repository.create(userId, title);
        meterRegistry.counter("communication.conversations.created").increment();
        return created;
    }

    @Transactional(readOnly = true)
    public PageResult<Conversation> list(UUID userId, int page, int size) {
        long offset = (long) page * size;
        return PageResult.of(repository.list(userId, size, offset), page, size, repository.count(userId));
    }

    @Transactional(readOnly = true)
    public Conversation get(UUID userId, UUID conversationId) {
        return repository.find(userId, conversationId)
                .orElseThrow(() -> new com.personalassistant.communication.api.CommunicationException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND",
                        "The requested conversation was not found"));
    }

    @Transactional
    public Conversation rename(UUID userId, UUID conversationId, String title) {
        return repository.rename(userId, conversationId, title);
    }

    @Transactional
    public void delete(UUID userId, UUID conversationId) {
        repository.delete(userId, conversationId);
    }

    @Transactional
    public Message sendMessage(UUID userId, UUID conversationId, String content) {
        Message created = repository.createUserMessage(userId, conversationId, content);
        meterRegistry.counter("communication.messages.created", "role", "USER").increment();
        return created;
    }

    @Transactional(readOnly = true)
    public PageResult<Message> messages(UUID userId, UUID conversationId, int page, int size) {
        long offset = (long) page * size;
        return PageResult.of(repository.messages(userId, conversationId, size, offset), page, size,
                repository.messageCount(userId, conversationId));
    }
}
