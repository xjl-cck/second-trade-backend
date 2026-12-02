package org.example.secondhandtradingplatform.config.rabbitmq;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration
public class RabbitMqConfig {

    private static final Logger log = LoggerFactory.getLogger(RabbitMqConfig.class);

    private final RabbitMqProperties properties;

    public RabbitMqConfig(RabbitMqProperties properties) {
        this.properties = properties;
    }

    @Bean
    public DirectExchange orderExchange() {
        return new DirectExchange(properties.getOrderExchange(), true, false);
    }

    @Bean
    public Queue orderQueue() {
        return durableQueueWithDeadLetter(properties.getOrderQueue());
    }

    @Bean
    public Binding orderBinding(@Qualifier("orderExchange") DirectExchange orderExchange,
                                @Qualifier("orderQueue") Queue orderQueue) {
        return BindingBuilder.bind(orderQueue).to(orderExchange).with(properties.getOrderRoutingKey());
    }

    @Bean
    public Queue orderCloseQueue() {
        return durableQueueWithDeadLetter(properties.getOrderCloseQueue());
    }

    @Bean
    public Binding orderCloseBinding(@Qualifier("orderExchange") DirectExchange orderExchange,
                                     @Qualifier("orderCloseQueue") Queue orderCloseQueue) {
        return BindingBuilder.bind(orderCloseQueue)
                .to(orderExchange)
                .with(properties.getOrderCloseRoutingKey());
    }

    @Bean
    public DirectExchange favoriteExchange() {
        return new DirectExchange(properties.getFavoriteExchange(), true, false);
    }

    @Bean
    public Queue favoriteQueue() {
        return durableQueueWithDeadLetter(properties.getFavoriteQueue());
    }

    @Bean
    public Binding favoriteBinding(@Qualifier("favoriteExchange") DirectExchange favoriteExchange,
                                   @Qualifier("favoriteQueue") Queue favoriteQueue) {
        return BindingBuilder.bind(favoriteQueue).to(favoriteExchange).with(properties.getFavoriteRoutingKey());
    }

    @Bean
    public DirectExchange productExchange() {
        return new DirectExchange(properties.getProductExchange(), true, false);
    }

    @Bean
    public Queue productQueue() {
        return durableQueueWithDeadLetter(properties.getProductQueue());
    }

    @Bean
    public Binding productBinding(@Qualifier("productExchange") DirectExchange productExchange,
                                  @Qualifier("productQueue") Queue productQueue) {
        return BindingBuilder.bind(productQueue).to(productExchange).with(properties.getProductRoutingKey());
    }

    @Bean
    public DirectExchange chatExchange() {
        return new DirectExchange(properties.getChatExchange(), true, false);
    }

    @Bean
    public Queue chatQueue() {
        return durableQueueWithDeadLetter(properties.getChatQueue());
    }

    @Bean
    public Binding chatBinding(@Qualifier("chatExchange") DirectExchange chatExchange,
                               @Qualifier("chatQueue") Queue chatQueue) {
        return BindingBuilder.bind(chatQueue).to(chatExchange).with(properties.getChatRoutingKey());
    }

    @Bean
    public DirectExchange systemExchange() {
        return new DirectExchange(properties.getSystemExchange(), true, false);
    }

    @Bean
    public Queue systemQueue() {
        return durableQueueWithDeadLetter(properties.getSystemQueue());
    }

    @Bean
    public Binding systemBinding(@Qualifier("systemExchange") DirectExchange systemExchange,
                                 @Qualifier("systemQueue") Queue systemQueue) {
        return BindingBuilder.bind(systemQueue).to(systemExchange).with(properties.getSystemRoutingKey());
    }

    @Bean
    public DirectExchange deadLetterExchange() {
        return new DirectExchange(properties.getDeadLetterExchange(), true, false);
    }

    @Bean
    public Queue deadLetterQueue() {
        return QueueBuilder.durable(properties.getDeadLetterQueue()).build();
    }

    @Bean
    public Binding deadLetterBinding(@Qualifier("deadLetterExchange") DirectExchange deadLetterExchange,
                                    @Qualifier("deadLetterQueue") Queue deadLetterQueue) {
        return BindingBuilder.bind(deadLetterQueue)
                .to(deadLetterExchange)
                .with(properties.getDeadLetterRoutingKey());
    }

    @Bean
    public MessageRecoverer rabbitMessageRecoverer(RabbitTemplate rabbitTemplate) {
        RepublishMessageRecoverer otherRecoverer = new RepublishMessageRecoverer(
                rabbitTemplate,
                properties.getDeadLetterExchange(),
                properties.getDeadLetterRoutingKey());
        return (message, cause) -> {
            if (properties.getProductQueue().equals(message.getMessageProperties().getConsumerQueue())) {
                log.error("ALERT product cache eviction exhausted retries, messageId={}, queue={}",
                        message.getMessageProperties().getMessageId(), properties.getProductQueue(), cause);
                // 由 broker 将被拒绝的持久消息转入该队列配置的死信交换机。
                throw new AmqpRejectAndDontRequeueException("Product cache eviction exhausted retries", cause);
            }
            otherRecoverer.recover(message, cause);
        };
    }

    @Bean
    public MessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        RabbitTemplate rabbitTemplate = new RabbitTemplate(connectionFactory);
        rabbitTemplate.setMessageConverter(messageConverter);
        // 路由不到队列时让 broker 退回消息，outbox 才能把这种“发出去但没人收”的情况判为失败并重试
        rabbitTemplate.setMandatory(true);
        return rabbitTemplate;
    }

    private Queue durableQueueWithDeadLetter(String queueName) {
        return QueueBuilder.durable(queueName)
                .withArguments(Map.of(
                        "x-dead-letter-exchange", properties.getDeadLetterExchange(),
                        "x-dead-letter-routing-key", properties.getDeadLetterRoutingKey()))
                .build();
    }
}
