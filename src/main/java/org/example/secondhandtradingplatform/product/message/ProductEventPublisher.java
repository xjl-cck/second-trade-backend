package org.example.secondhandtradingplatform.product.message;

import org.example.secondhandtradingplatform.common.message.RabbitDirectPublisher;
import org.example.secondhandtradingplatform.config.rabbitmq.RabbitMqProperties;
import org.springframework.stereotype.Component;

/**
 * 商品变更事件发布器：事务提交后直发 RabbitMQ。
 *
 * <p>这个事件只用于让商品详情/热门列表缓存失效。丢一条的后果是“旧库存、旧价格多显示一会儿”，
 * 详情缓存有 300s TTL 兜底，不值得为它付 outbox 的写入成本；而且写 outbox 会落在下单这个最热的
 * 事务里，代价最明显。</p>
 */
@Component
public class ProductEventPublisher {

    private final RabbitDirectPublisher directPublisher;
    private final RabbitMqProperties properties;

    public ProductEventPublisher(RabbitDirectPublisher directPublisher, RabbitMqProperties properties) {
        this.directPublisher = directPublisher;
        this.properties = properties;
    }

    /**
     * 在业务事务内调用即可，发送时机由 {@link RabbitDirectPublisher} 推到提交之后。
     */
    public void publish(Long productId, String reason) {
        if (productId == null) {
            return;
        }
        directPublisher.publishAfterCommit(
                properties.getProductExchange(),
                properties.getProductRoutingKey(),
                ProductChangedEvent.of(productId, reason));
    }
}
