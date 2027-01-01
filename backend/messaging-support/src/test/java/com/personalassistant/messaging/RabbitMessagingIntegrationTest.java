package com.personalassistant.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.propagation.TextMapSetter;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.core.MessageListener;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers(disabledWithoutDocker = true)
class RabbitMessagingIntegrationTest {
    private static final String USER = "messaging_test";
    private static final String PASSWORD = "messaging_test_password";

    @Container
    private static final GenericContainer<?> RABBIT = new GenericContainer<>(
            DockerImageName.parse("rabbitmq:4.4.0-management"))
            .withEnv("RABBITMQ_DEFAULT_USER", USER)
            .withEnv("RABBITMQ_DEFAULT_PASS", PASSWORD)
            .withExposedPorts(5672)
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    @Test
    void durableTopologyAndPublisherConfirmsAreReproducible() {
        CachingConnectionFactory connectionFactory = connectionFactory();
        try {
            RabbitMessagingConfiguration configuration = new RabbitMessagingConfiguration();
            RabbitAdmin admin = configuration.rabbitAdmin(connectionFactory);
            RabbitTemplate template = configuration.rabbitTemplate(connectionFactory);
            var topology = configuration.assistantMessagingTopology();
            for (Declarable declaration : topology.getDeclarables()) {
                if (declaration instanceof Exchange exchange) admin.declareExchange(exchange);
                else if (declaration instanceof Queue queue) admin.declareQueue(queue);
                else if (declaration instanceof Binding binding) admin.declareBinding(binding);
            }
            assertNotNull(admin.getQueueProperties(RabbitMessagingConfiguration.DEAD_LETTER_QUEUE));

            TopicExchange exchange = new TopicExchange(RabbitMessagingConfiguration.EVENT_EXCHANGE, true, false);
            Queue queue = new Queue("test.messaging.received.q", true);
            admin.declareQueue(queue);
            admin.declareBinding(BindingBuilder.bind(queue).to(exchange).with("test.#"));

            assertTrue(connectionFactory.isPublisherConfirms());
            assertFalse(connectionFactory.isSimplePublisherConfirms());
            assertTrue(connectionFactory.isPublisherReturns());
            RabbitEventPublisher publisher = new RabbitEventPublisher(template, JsonMapper.builder().build(),
                    RabbitMessagingConfiguration.EVENT_EXCHANGE, Duration.ofSeconds(5));
            EventEnvelope event = new EventEnvelope(UUID.randomUUID(), "test.event", "1.0", Instant.now(),
                    "test-producer", "TestAggregate", UUID.randomUUID(), UUID.randomUUID(), Map.of("value", "ok"));
            publisher.publish("test.event", event);

            var message = template.receive(queue.getName(), 2_000);
            assertNotNull(message);
            assertEquals(event.eventId().toString(), message.getMessageProperties().getMessageId());
            assertEquals("application/json", message.getMessageProperties().getContentType());

            EventPublishException returned = assertThrows(EventPublishException.class,
                    () -> publisher.publish("unrouted.event", event));
            assertEquals(true, returned.getMessage().contains("returned unroutable"));

            Queue failingQueue = new Queue("test.messaging.failure.q", true);
            admin.declareQueue(failingQueue);
            admin.declareBinding(BindingBuilder.bind(failingQueue).to(exchange).with("test.failure"));
            AtomicInteger deliveries = new AtomicInteger();
            SimpleMessageListenerContainer listener = new SimpleMessageListenerContainer(connectionFactory);
            listener.setQueueNames(failingQueue.getName());
            listener.setAcknowledgeMode(AcknowledgeMode.AUTO);
            listener.setMessageListener((MessageListener) delivery -> {
                deliveries.incrementAndGet();
                throw new IllegalStateException("retry test");
            });
            listener.setAdviceChain(configuration.eventListenerRetryInterceptor(template,
                    RabbitMessagingConfiguration.DEAD_LETTER_EXCHANGE));
            listener.start();
            try {
                template.convertAndSend(RabbitMessagingConfiguration.EVENT_EXCHANGE, "test.failure", "failure");
                var deadLetter = template.receive(RabbitMessagingConfiguration.DEAD_LETTER_QUEUE, 10_000);
                assertNotNull(deadLetter);
                assertEquals(4, deliveries.get());
            } finally {
                listener.stop();
            }
        } finally {
            connectionFactory.destroy();
        }
    }

    @Test
    void rabbitMqPreservesW3cTraceContextAcrossBrokerRoundTrip() {
        CachingConnectionFactory connectionFactory = connectionFactory();
        try {
            RabbitMessagingConfiguration configuration = new RabbitMessagingConfiguration();
            RabbitTemplate template = configuration.rabbitTemplate(connectionFactory);
            RabbitAdmin admin = configuration.rabbitAdmin(connectionFactory);
            admin.declareExchange(new TopicExchange(RabbitMessagingConfiguration.EVENT_EXCHANGE, true, false));
            Queue queue = new Queue("test.messaging.trace.q", true);
            admin.declareQueue(queue);
            admin.declareBinding(BindingBuilder.bind(queue)
                    .to(new TopicExchange(RabbitMessagingConfiguration.EVENT_EXCHANGE, true, false))
                    .with("test.trace"));

            String expectedTraceId = "4bf92f3577b34da6a3ce929d0e0e4736";
            Span parentSpan = Span.wrap(SpanContext.create(expectedTraceId,
                    "00f067aa0ba902b7", TraceFlags.getSampled(), TraceState.getDefault()));
            try {
                assertTrue(parentSpan.getSpanContext().isValid(), parentSpan.getSpanContext().toString());
                Message message = new Message("trace-probe".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        new MessageProperties());
                TextMapSetter<Message> setter = (carrier, key, value) ->
                        carrier.getMessageProperties().setHeader(key, value);
                W3CTraceContextPropagator.getInstance()
                        .inject(Context.root().with(parentSpan), message, setter);
                assertTrue(message.getMessageProperties().getHeaders().containsKey("traceparent"),
                        message.getMessageProperties().getHeaders().toString());
                template.send(RabbitMessagingConfiguration.EVENT_EXCHANGE, "test.trace", message);
            } finally {
                parentSpan.end();
            }

            var received = template.receive(queue.getName(), 2_000);
            assertNotNull(received);
            Object traceparentHeader = received.getMessageProperties().getHeaders().get("traceparent");
            String traceparent = traceparentHeader instanceof byte[] bytes
                    ? new String(bytes, java.nio.charset.StandardCharsets.UTF_8) : (String) traceparentHeader;
            assertNotNull(traceparent);
            assertTrue(traceparent.matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01"));
            assertEquals(expectedTraceId, traceparent.substring(3, 35));
        } finally {
            connectionFactory.destroy();
        }
    }

    private static CachingConnectionFactory connectionFactory() {
        CachingConnectionFactory factory = new CachingConnectionFactory(RABBIT.getHost(), RABBIT.getMappedPort(5672));
        factory.setUsername(USER);
        factory.setPassword(PASSWORD);
        return factory;
    }
}
