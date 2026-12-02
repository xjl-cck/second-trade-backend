package org.example.secondhandtradingplatform.config.rabbitmq;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ProductCacheRabbitConfigTest {

    @Test
    void productQueueIsDurableAndDeadLettersOnRejection() {
        RabbitMqProperties properties = properties();
        RabbitMqConfig config = new RabbitMqConfig(properties);

        Queue queue = config.productQueue();

        assertTrue(config.productExchange().isDurable());
        assertTrue(queue.isDurable());
        assertTrue(config.deadLetterExchange().isDurable());
        assertTrue(config.deadLetterQueue().isDurable());
        assertEquals("platform.dead-letter", queue.getArguments().get("x-dead-letter-exchange"));
        assertEquals("platform.dead-letter", queue.getArguments().get("x-dead-letter-routing-key"));
    }

    @Test
    void exhaustedProductCacheMessageIsRejectedForBrokerDeadLettering() {
        RabbitMqConfig config = new RabbitMqConfig(properties());
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        MessageRecoverer recoverer = config.rabbitMessageRecoverer(rabbitTemplate);
        Message message = MessageBuilder.withBody(new byte[0]).build();
        message.getMessageProperties().setConsumerQueue("product.cache.evict");
        message.getMessageProperties().setMessageId("product-event-1");

        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> recoverer.recover(message, new IllegalStateException("Redis unavailable")));
        verifyNoInteractions(rabbitTemplate);
    }

    private RabbitMqProperties properties() {
        RabbitMqProperties properties = new RabbitMqProperties();
        properties.setProductExchange("product.events");
        properties.setProductQueue("product.cache.evict");
        properties.setDeadLetterExchange("platform.dead-letter");
        properties.setDeadLetterQueue("platform.dead-letter.queue");
        properties.setDeadLetterRoutingKey("platform.dead-letter");
        return properties;
    }
}
