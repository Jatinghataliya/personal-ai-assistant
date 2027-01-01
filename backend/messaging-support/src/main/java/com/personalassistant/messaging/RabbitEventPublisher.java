package com.personalassistant.messaging;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class RabbitEventPublisher {
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final String exchange;
    private final Duration confirmTimeout;

    public RabbitEventPublisher(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper,
                                @Value("${assistant.messaging.exchange:assistant.events.v1}") String exchange,
                                @Value("${assistant.messaging.publisher-confirm-timeout:PT5S}") Duration confirmTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.exchange = exchange;
        this.confirmTimeout = confirmTimeout;
    }

    public void publish(String routingKey, EventEnvelope event) {
        if (routingKey == null || routingKey.isBlank()) {
            throw new IllegalArgumentException("routingKey is required");
        }
        final String json;
        try {
            json = objectMapper.writeValueAsString(event);
        } catch (RuntimeException exception) {
            throw new EventPublishException("Event serialization failed", exception);
        }

        CorrelationData confirmation = new CorrelationData(event.eventId().toString());
        rabbitTemplate.convertAndSend(exchange, routingKey, json, message -> {
            message.getMessageProperties().setContentType("application/json");
            message.getMessageProperties().setMessageId(event.eventId().toString());
            message.getMessageProperties().setCorrelationId(event.correlationId().toString());
            return message;
        }, confirmation);

        try {
            CorrelationData.Confirm result = confirmation.getFuture().get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!result.ack()) {
                throw new EventPublishException("RabbitMQ negatively acknowledged event " + event.eventId());
            }
            if (confirmation.getReturned() != null) {
                throw new EventPublishException("RabbitMQ returned unroutable event " + event.eventId());
            }
        } catch (EventPublishException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new EventPublishException("RabbitMQ publish confirmation failed for event " + event.eventId(), exception);
        }
    }
}
