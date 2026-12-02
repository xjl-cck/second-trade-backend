package org.example.secondhandtradingplatform.product.message;

import org.example.secondhandtradingplatform.config.rabbitmq.RabbitMqProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ProductEventPublisherTest {

    private RabbitTemplate rabbitTemplate;
    private ProductEventPublisher publisher;

    @BeforeEach
    void setUp() {
        rabbitTemplate = mock(RabbitTemplate.class);
        RabbitMqProperties properties = new RabbitMqProperties();
        properties.setProductExchange("product.events");
        properties.setProductRoutingKey("product.changed");
        publisher = new ProductEventPublisher(rabbitTemplate, properties, 3, 1, 0);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void sendsPersistentMessageAfterCommit() {
        confirmSuccess();
        TransactionSynchronizationManager.initSynchronization();

        publisher.publish(9L, ProductChangedEvent.REASON_STOCK_DEDUCTED);
        verifyNoInteractions(rabbitTemplate);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        ArgumentCaptor<MessagePostProcessor> processor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbitTemplate).convertAndSend(eq("product.events"), eq("product.changed"),
                any(ProductChangedEvent.class), processor.capture(), any(CorrelationData.class));
        Message message = processor.getValue().postProcessMessage(MessageBuilder.withBody(new byte[0]).build());
        assertNotNull(message.getMessageProperties().getMessageId());
        assertEquals(MessageDeliveryMode.PERSISTENT, message.getMessageProperties().getDeliveryMode());
    }

    @Test
    void doesNotSendOnRollback() {
        TransactionSynchronizationManager.initSynchronization();
        publisher.publish(9L, ProductChangedEvent.REASON_STOCK_DEDUCTED);

        TransactionSynchronizationManager.getSynchronizations().forEach(s ->
                s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verifyNoInteractions(rabbitTemplate);
    }

    @Test
    void retriesNackWithSameMessageId() {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            boolean ack = attempts.incrementAndGet() == 3;
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "nack"));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        publisher.publish(9L, ProductChangedEvent.REASON_STOCK_DEDUCTED);

        ArgumentCaptor<CorrelationData> correlations = ArgumentCaptor.forClass(CorrelationData.class);
        verify(rabbitTemplate, times(3)).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), correlations.capture());
        assertEquals(correlations.getAllValues().get(0).getId(), correlations.getAllValues().get(1).getId());
        assertEquals(correlations.getAllValues().get(0).getId(), correlations.getAllValues().get(2).getId());
    }

    @Test
    void retriesReturnedMessageAndStopsOnSuccess() {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            if (attempts.incrementAndGet() == 1) {
                correlation.setReturned(new ReturnedMessage(new Message(new byte[0]), 312, "NO_ROUTE",
                        "product.events", "product.changed"));
            }
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        publisher.publish(9L, ProductChangedEvent.REASON_STOCK_DEDUCTED);

        verify(rabbitTemplate, times(2)).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));
    }

    @Test
    void retriesTimeoutUntilLimit() {
        publisher.publish(9L, ProductChangedEvent.REASON_STOCK_DEDUCTED);

        verify(rabbitTemplate, times(3)).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));
    }

    @Test
    void retriesConnectionFailure() {
        AtomicInteger attempts = new AtomicInteger();
        doAnswer(invocation -> {
            if (attempts.incrementAndGet() == 1) {
                throw new AmqpException("broker unavailable");
            }
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));

        publisher.publish(9L, ProductChangedEvent.REASON_STOCK_DEDUCTED);

        verify(rabbitTemplate, times(2)).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));
    }

    @Test
    void ignoresNullProductId() {
        publisher.publish(null, ProductChangedEvent.REASON_STOCK_RESTORED);
        verifyNoInteractions(rabbitTemplate);
    }

    private void confirmSuccess() {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(4);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).convertAndSend(eq("product.events"), eq("product.changed"),
                any(), any(MessagePostProcessor.class), any(CorrelationData.class));
    }
}
