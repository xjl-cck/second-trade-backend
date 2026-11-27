package org.example.secondhandtradingplatform.order.message;

import org.example.secondhandtradingplatform.common.message.RabbitDirectPublisher;
import org.example.secondhandtradingplatform.config.rabbitmq.RabbitMqProperties;
import org.example.secondhandtradingplatform.system.message.SystemNotificationEvent;
import org.example.secondhandtradingplatform.system.message.SystemNotificationPublisher;
import org.springframework.stereotype.Component;

/**
 * 订单事件发布器：事务提交后直发 RabbitMQ。
 *
 * <p>订单状态事件只用于给买卖双方推实时状态提醒，消费端只做 WebSocket 广播，不写业务数据；
 * 丢了用户少收一条提醒，订单状态本身在库里是唯一真相，所以不需要 outbox。</p>
 *
 * <p>本类会把同一笔订单事件再派生成买家、卖家两条站内通知，这两条同样走
 * {@link RabbitDirectPublisher} 的提交后发送 —— 三次注册都发生在业务事务内，
 * 提交后按注册顺序依次发出。</p>
 */
@Component
public class OrderEventPublisher {

    private final RabbitDirectPublisher directPublisher;
    private final RabbitMqProperties properties;
    private final SystemNotificationPublisher systemNotificationPublisher;

    public OrderEventPublisher(RabbitDirectPublisher directPublisher,
                               RabbitMqProperties properties,
                               SystemNotificationPublisher systemNotificationPublisher) {
        this.directPublisher = directPublisher;
        this.properties = properties;
        this.systemNotificationPublisher = systemNotificationPublisher;
    }

    public void publish(OrderStatusEvent event) {
        directPublisher.publishAfterCommit(properties.getOrderExchange(), properties.getOrderRoutingKey(), event);
        publishSystemNotifications(event);
    }

    private void publishSystemNotifications(OrderStatusEvent event) {
        publishSystemNotification(event, event.getBuyerId());
        if (event.getSellerId() != null && !event.getSellerId().equals(event.getBuyerId())) {
            publishSystemNotification(event, event.getSellerId());
        }
    }

    private void publishSystemNotification(OrderStatusEvent event, Long recipientId) {
        if (recipientId == null) {
            return;
        }
        SystemNotificationEvent notification = new SystemNotificationEvent();
        notification.setRecipientId(recipientId);
        notification.setTitle("订单状态更新");
        notification.setContent(event.getStatusText());
        notification.setRelatedType("order");
        notification.setRelatedId(event.getOrderId());
        notification.setEventTime(event.getEventTime());
        systemNotificationPublisher.publish(notification);
    }
}
