package org.example.secondhandtradingplatform.common.message;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

/**
 * 事务提交后直发 RabbitMQ。
 *
 * <p>用于“丢了只影响实时性/缓存新鲜度”的事件：聊天推送、商品缓存失效、站内通知、订单状态提醒。
 * 这些事件都有 TTL、查库或重连补发兜底，不值得为它们付 outbox 的写放大（每次业务操作多 N 次 insert）
 * 和最多 2s 的投递延迟。</p>
 *
 * <p>有业务副作用的关单命令仍走 {@code OutboxService}，由
 * {@link org.example.secondhandtradingplatform.outbox.OutboxRelay} 保证不丢、可重放。</p>
 *
 * <p>两条硬约束：</p>
 * <ul>
 *   <li>只在 {@code afterCommit} 里发。事务内发会在业务回滚后留下“幽灵消息”；</li>
 *   <li>发送失败只记日志，不抛给调用方。此时事务已经提交，抛异常既回滚不了业务，
 *       还会打断同一事务里后续事件的发送。</li>
 * </ul>
 */
@Component
public class RabbitDirectPublisher {

    private static final Logger log = LoggerFactory.getLogger(RabbitDirectPublisher.class);

    private final RabbitTemplate rabbitTemplate;

    public RabbitDirectPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    /**
     * 有事务时注册到提交之后发送，没有事务时立即发送。
     * 必须在业务事务内调用（不能放在其它 afterCommit 回调里调用，那时注册的同步器不会被执行）。
     */
    public void publishAfterCommit(String exchange, String routingKey, Object payload) {
        Runnable send = () -> send(exchange, routingKey, payload);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
            return;
        }
        send.run();
    }

    private void send(String exchange, String routingKey, Object payload) {
        try {
            rabbitTemplate.convertAndSend(exchange, routingKey, payload, message -> {
                // 和 outbox 投递保持一致：带上消息 ID，方便按 ID 追踪单条消息
                message.getMessageProperties().setMessageId(UUID.randomUUID().toString());
                return message;
            });
        } catch (RuntimeException exception) {
            log.warn("Event publish failed, exchange={}, routingKey={}, payloadType={}",
                    exchange, routingKey,
                    payload == null ? "null" : payload.getClass().getSimpleName(),
                    exception);
        }
    }
}
