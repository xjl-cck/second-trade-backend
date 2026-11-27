package org.example.secondhandtradingplatform.chat.message;

import org.example.secondhandtradingplatform.chat.dto.ChatMessageResponse;
import org.example.secondhandtradingplatform.common.message.RabbitDirectPublisher;
import org.example.secondhandtradingplatform.config.rabbitmq.RabbitMqProperties;
import org.springframework.stereotype.Component;

/**
 * 聊天消息事件发布器：事务提交后直发 RabbitMQ。
 *
 * <p>聊天是最高频的事件（每条消息一次），走 outbox 会让每条消息多一次 insert 和两次状态 update，
 * 写放大最不划算。这里丢一条只影响“实时推送”，消息本身已落库，对方重连时由
 * {@code replayUnreadMessages} 按未读补发（客户端按消息 ID 去重），所以不需要 outbox 的可靠投递。</p>
 */
@Component
public class ChatMessagePublisher {

    private final RabbitDirectPublisher directPublisher;
    private final RabbitMqProperties properties;

    public ChatMessagePublisher(RabbitDirectPublisher directPublisher, RabbitMqProperties properties) {
        this.directPublisher = directPublisher;
        this.properties = properties;
    }

    public void publish(ChatMessageResponse message) {
        ChatMessageEvent event = new ChatMessageEvent();
        event.setMessage(message);
        directPublisher.publishAfterCommit(properties.getChatExchange(), properties.getChatRoutingKey(), event);
    }
}
