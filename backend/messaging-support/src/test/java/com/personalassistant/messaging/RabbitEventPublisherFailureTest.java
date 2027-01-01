package com.personalassistant.messaging;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.core.MessagePostProcessor;
import tools.jackson.databind.json.JsonMapper;

class RabbitEventPublisherFailureTest {
    @Test
    void negativePublisherConfirmIsReportedAsFailure() {
        RabbitTemplate rabbitTemplate = templateReturning(confirmation ->
                confirmation.getFuture().complete(new CorrelationData.Confirm(false, "broker nack")));
        RabbitEventPublisher publisher = publisher(rabbitTemplate, Duration.ofSeconds(1));

        EventPublishException error = assertThrows(EventPublishException.class,
                () -> publisher.publish("test.event", event()));

        assertTrue(error.getMessage().contains("negatively acknowledged"));
    }

    @Test
    void publisherConfirmTimeoutIsNotReportedAsSuccess() {
        RabbitEventPublisher publisher = publisher(mock(RabbitTemplate.class), Duration.ofMillis(10));

        EventPublishException error = assertThrows(EventPublishException.class,
                () -> publisher.publish("test.event", event()));

        assertTrue(error.getMessage().contains("confirmation failed"));
    }

    @Test
    void brokerConnectionFailureIsNotReportedAsSuccess() {
        RabbitTemplate rabbitTemplate = templateReturning(confirmation ->
                confirmation.getFuture().completeExceptionally(new IOException("broker connection closed")));
        RabbitEventPublisher publisher = publisher(rabbitTemplate, Duration.ofSeconds(1));

        EventPublishException error = assertThrows(EventPublishException.class,
                () -> publisher.publish("test.event", event()));

        assertTrue(error.getMessage().contains("confirmation failed"));
    }

    private static RabbitTemplate templateReturning(ConfirmationAction action) {
        RabbitTemplate template = mock(RabbitTemplate.class);
        doAnswer(invocation -> {
            action.complete(invocation.getArgument(4));
            return null;
        }).when(template).convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class),
                any(CorrelationData.class));
        return template;
    }

    private static RabbitEventPublisher publisher(RabbitTemplate template, Duration timeout) {
        return new RabbitEventPublisher(template, JsonMapper.builder().build(), "assistant.events.v1", timeout);
    }

    private static EventEnvelope event() {
        return new EventEnvelope(UUID.randomUUID(), "test.event", "1.0", Instant.now(), "test-producer",
                "TestAggregate", UUID.randomUUID(), UUID.randomUUID(), Map.of());
    }

    @FunctionalInterface
    private interface ConfirmationAction {
        void complete(CorrelationData confirmation);
    }
}
