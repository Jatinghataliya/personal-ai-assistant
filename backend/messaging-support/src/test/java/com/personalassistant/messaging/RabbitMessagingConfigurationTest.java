package com.personalassistant.messaging;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.connection.CachingConnectionFactory;

class RabbitMessagingConfigurationTest {
    @Test
    void sharedRabbitTemplateConfigurationEnablesCorrelatedConfirmsAndReturns() {
        CachingConnectionFactory connectionFactory = new CachingConnectionFactory();
        try {
            new RabbitMessagingConfiguration().rabbitTemplate(connectionFactory);

            assertTrue(connectionFactory.isPublisherConfirms());
            assertFalse(connectionFactory.isSimplePublisherConfirms());
            assertTrue(connectionFactory.isPublisherReturns());
        } finally {
            connectionFactory.destroy();
        }
    }
}
