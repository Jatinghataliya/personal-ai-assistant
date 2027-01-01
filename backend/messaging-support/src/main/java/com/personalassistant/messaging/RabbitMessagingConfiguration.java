package com.personalassistant.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.annotation.EnableRabbit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.aopalliance.intercept.MethodInterceptor;

@Configuration
@EnableRabbit
public class RabbitMessagingConfiguration {
    public static final String EVENT_EXCHANGE = "assistant.events.v1";
    public static final String DEAD_LETTER_EXCHANGE = "assistant.events.dlx.v1";
    public static final String DEAD_LETTER_QUEUE = "assistant.events.dead-letter.q";

    @Bean
    Declarables assistantMessagingTopology() {
        TopicExchange events = new TopicExchange(EVENT_EXCHANGE, true, false);
        TopicExchange deadLetters = new TopicExchange(DEAD_LETTER_EXCHANGE, true, false);
        Queue deadLetterQueue = new Queue(DEAD_LETTER_QUEUE, true, false, false);
        Binding deadLetterBinding = BindingBuilder.bind(deadLetterQueue).to(deadLetters).with("#");
        return new Declarables(events, deadLetters, deadLetterQueue, deadLetterBinding);
    }

    @Bean
    RabbitAdmin rabbitAdmin(CachingConnectionFactory connectionFactory) {
        configurePublisherReliability(connectionFactory);
        return new RabbitAdmin(connectionFactory);
    }

    @Bean
    RabbitTemplate rabbitTemplate(CachingConnectionFactory connectionFactory) {
        configurePublisherReliability(connectionFactory);
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMandatory(true);
        template.setObservationEnabled(true);
        template.setReturnsCallback(returned -> { });
        return template;
    }

    private static void configurePublisherReliability(CachingConnectionFactory connectionFactory) {
        connectionFactory.setPublisherConfirmType(CachingConnectionFactory.ConfirmType.CORRELATED);
        connectionFactory.setPublisherReturns(true);
    }

    @Bean
    MethodInterceptor eventListenerRetryInterceptor(
            RabbitTemplate rabbitTemplate,
            @Value("${assistant.messaging.dead-letter-exchange:" + DEAD_LETTER_EXCHANGE + "}") String deadLetterExchange) {
        RepublishMessageRecoverer recoverer = new RepublishMessageRecoverer(rabbitTemplate, deadLetterExchange, "dead");
        return RetryInterceptorBuilder.stateless()
                .maxRetries(3)
                .backOffOptions(500, 2.0, 5_000)
                .recoverer(recoverer)
                .build();
    }

    @Bean(name = "eventListenerContainerFactory")
    SimpleRabbitListenerContainerFactory eventListenerContainerFactory(
            ConnectionFactory connectionFactory, MethodInterceptor eventListenerRetryInterceptor) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(eventListenerRetryInterceptor);
        factory.setObservationEnabled(true);
        return factory;
    }
}
