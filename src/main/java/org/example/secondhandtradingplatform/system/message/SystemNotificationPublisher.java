package org.example.secondhandtradingplatform.system.message;

import org.example.secondhandtradingplatform.common.message.RabbitDirectPublisher;
import org.example.secondhandtradingplatform.config.rabbitmq.RabbitMqProperties;
import org.springframework.stereotype.Component;

/**
 * 系统通知发布器：事务提交后直发 RabbitMQ。
 *
 * <p>通知本身会写 {@code system_notification} 表，丢一条 MQ 消息只是用户少收一次实时弹窗，
 * 打开通知列表仍然能看到，所以不需要 outbox 的可靠投递。</p>
 */
@Component
public class SystemNotificationPublisher {

    private final RabbitDirectPublisher directPublisher;
    private final RabbitMqProperties properties;

    public SystemNotificationPublisher(RabbitDirectPublisher directPublisher, RabbitMqProperties properties) {
        this.directPublisher = directPublisher;
        this.properties = properties;
    }

    public void publish(SystemNotificationEvent event) {
        directPublisher.publishAfterCommit(properties.getSystemExchange(), properties.getSystemRoutingKey(), event);
    }
}
