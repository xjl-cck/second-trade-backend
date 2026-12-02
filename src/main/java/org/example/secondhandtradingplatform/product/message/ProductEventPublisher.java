package org.example.secondhandtradingplatform.product.message;

import org.example.secondhandtradingplatform.config.rabbitmq.RabbitMqProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 商品变更事务提交后直发缓存失效通知，并等待 Broker 确认。 */
@Component
public class ProductEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(ProductEventPublisher.class);

    private final RabbitTemplate rabbitTemplate;
    private final RabbitMqProperties properties;
    private final int maxAttempts;
    private final long confirmTimeoutMs;
    private final long retryIntervalMs;

    public ProductEventPublisher(RabbitTemplate rabbitTemplate, RabbitMqProperties properties,
                                 @Value("${app.rabbitmq.product-publish-max-attempts:3}") int maxAttempts,
                                 @Value("${app.rabbitmq.product-confirm-timeout-ms:5000}") long confirmTimeoutMs,
                                 @Value("${app.rabbitmq.product-retry-interval-ms:200}") long retryIntervalMs) {
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
        this.maxAttempts = maxAttempts;
        this.confirmTimeoutMs = confirmTimeoutMs;
        this.retryIntervalMs = retryIntervalMs;
    }

    public void publish(Long productId, String reason) {
        if (productId == null) {
            return;
        }
        ProductChangedEvent event = ProductChangedEvent.of(productId, reason);
        String messageId = UUID.randomUUID().toString();
        Runnable send = () -> sendWithRetries(event, messageId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private void sendWithRetries(ProductChangedEvent event, String messageId) {
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                CorrelationData correlation = new CorrelationData(messageId);
                rabbitTemplate.convertAndSend(properties.getProductExchange(), properties.getProductRoutingKey(),
                        event, message -> {
                            message.getMessageProperties().setMessageId(messageId);
                            message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                            return message;
                        }, correlation);
                CorrelationData.Confirm confirm = correlation.getFuture().get(confirmTimeoutMs, TimeUnit.MILLISECONDS);
                if (confirm == null || !confirm.isAck()) {
                    throw new IllegalStateException("broker nack: " + (confirm == null ? "no confirm" : confirm.getReason()));
                }
                if (correlation.getReturned() != null) {
                    throw new IllegalStateException("message unroutable: " + correlation.getReturned().getReplyText());
                }
                return;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                log.error("Product cache event publish interrupted, messageId={}, productId={}",
                        messageId, event.getProductId(), exception);
                return;
            } catch (Exception exception) {
                if (attempt == maxAttempts) {
                    log.error("ALERT product cache event publish failed, messageId={}, productId={}, attempts={}",
                            messageId, event.getProductId(), attempt, exception);
                    return;
                }
                log.warn("Product cache event publish retry, messageId={}, attempt={}", messageId, attempt, exception);
                try {
                    TimeUnit.MILLISECONDS.sleep(retryIntervalMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    log.error("Product cache event retry interrupted, messageId={}, productId={}",
                            messageId, event.getProductId(), interrupted);
                    return;
                }
            }
        }
    }
}
