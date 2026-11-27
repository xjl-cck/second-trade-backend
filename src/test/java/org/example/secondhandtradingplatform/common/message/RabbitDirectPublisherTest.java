package org.example.secondhandtradingplatform.common.message;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class RabbitDirectPublisherTest {

    private RabbitTemplate rabbitTemplate;
    private RabbitDirectPublisher publisher;

    @BeforeEach
    void setUp() {
        rabbitTemplate = mock(RabbitTemplate.class);
        publisher = new RabbitDirectPublisher(rabbitTemplate);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("没有事务时立即发送，并给消息带上 messageId")
    void sendsImmediatelyWithoutTransaction() {
        publisher.publishAfterCommit("product.events", "product.changed", "payload");

        ArgumentCaptor<MessagePostProcessor> processor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbitTemplate).convertAndSend(eq("product.events"), eq("product.changed"), eq("payload"),
                processor.capture());
        Message message = processor.getValue()
                .postProcessMessage(MessageBuilder.withBody(new byte[0]).build());
        assertNotNull(message.getMessageProperties().getMessageId());
    }

    @Test
    @DisplayName("事务内不发送，提交之后才发送")
    void sendsOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit("order.events", "order.status", "payload");
        verifyNoInteractions(rabbitTemplate);

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(rabbitTemplate).convertAndSend(eq("order.events"), eq("order.status"), eq("payload"),
                any(MessagePostProcessor.class));
    }

    @Test
    @DisplayName("事务回滚（没有走提交回调）时不发送")
    void sendsNothingWhenTransactionRollsBack() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit("order.events", "order.status", "payload");
        // 回滚时 Spring 只调用 afterCompletion，不会调用 afterCommit
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(synchronization -> synchronization.afterCompletion(
                        TransactionSynchronization.STATUS_ROLLED_BACK));

        verifyNoInteractions(rabbitTemplate);
    }

    @Test
    @DisplayName("发送失败只记日志，不把异常抛给调用方")
    void swallowsPublishFailure() {
        doThrow(new AmqpException("broker down"))
                .when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), any(), any(MessagePostProcessor.class));

        assertDoesNotThrow(() -> publisher.publishAfterCommit("chat.events", "chat.message", "payload"));
    }

    @Test
    @DisplayName("同一事务里的多条事件各自注册，互不影响")
    void publishesEveryRegisteredEvent() {
        TransactionSynchronizationManager.initSynchronization();

        publisher.publishAfterCommit("order.events", "order.status", "first");
        publisher.publishAfterCommit("system.events", "system.notification", "second");

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);

        verify(rabbitTemplate).convertAndSend(eq("order.events"), eq("order.status"), eq("first"),
                any(MessagePostProcessor.class));
        verify(rabbitTemplate).convertAndSend(eq("system.events"), eq("system.notification"), eq("second"),
                any(MessagePostProcessor.class));
    }
}
