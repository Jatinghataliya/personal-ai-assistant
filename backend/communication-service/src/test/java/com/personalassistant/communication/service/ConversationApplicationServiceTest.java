package com.personalassistant.communication.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personalassistant.communication.domain.Conversation;
import com.personalassistant.communication.domain.Message;
import com.personalassistant.communication.persistence.ConversationRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ConversationApplicationServiceTest {
    private static final UUID OWNER = UUID.randomUUID();
    private static final UUID CONVERSATION_ID = UUID.randomUUID();
    @Mock
    private ConversationRepository repository;
    private ConversationApplicationService service;

    @BeforeEach
    void setUp() {
        service = new ConversationApplicationService(repository, new SimpleMeterRegistry(), java.time.Duration.ofSeconds(120));
    }

    @Test
    void createsConversationForTheResolvedApplicationOwner() {
        Conversation expected = new Conversation(CONVERSATION_ID, "Java", "ACTIVE", Instant.now(), Instant.now(), 0);
        when(repository.create(OWNER, "Java")).thenReturn(expected);

        assertEquals(expected, service.create(OWNER, "Java"));
        verify(repository).create(OWNER, "Java");
    }

    @Test
    void listsOnlyRepositoryPageAndPreservesPaginationMetadata() {
        Conversation conversation = new Conversation(CONVERSATION_ID, "Java", "ACTIVE", Instant.now(), Instant.now(), 2);
        when(repository.list(OWNER, 10, 20)).thenReturn(List.of(conversation));
        when(repository.count(OWNER)).thenReturn(21L);

        var page = service.list(OWNER, 2, 10);

        assertEquals(List.of(conversation), page.data());
        assertEquals(new com.personalassistant.communication.domain.PageResult.Page(2, 10, 21, 3), page.page());
    }

    @Test
    void persistsOnlyUserMessages() {
        Message expected = new Message(UUID.randomUUID(), CONVERSATION_ID, 1, "USER", "Hello", Instant.now());
        when(repository.createUserMessage(OWNER, CONVERSATION_ID, "Hello")).thenReturn(expected);

        assertEquals(expected, service.sendMessage(OWNER, CONVERSATION_ID, "Hello"));
        verify(repository).createUserMessage(OWNER, CONVERSATION_ID, "Hello");
    }
}
