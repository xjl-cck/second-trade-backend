package org.example.secondhandtradingplatform.product.message;

import org.example.secondhandtradingplatform.common.cache.RedisCacheService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ProductCacheEvictConsumerTest {

    private RedisCacheService redisCacheService;
    private ProductCacheEvictConsumer consumer;

    @BeforeEach
    void setUp() {
        redisCacheService = mock(RedisCacheService.class);
        consumer = new ProductCacheEvictConsumer(redisCacheService);
    }

    @Test
    @DisplayName("收到商品变更事件后清理详情缓存和榜单缓存")
    void evictsCaches() {
        consumer.consume(ProductChangedEvent.of(7L, ProductChangedEvent.REASON_STOCK_DEDUCTED));

        verify(redisCacheService).deleteOrThrow("product:detail:7");
        verify(redisCacheService).deleteByPatternOrThrow("product:hot:*");
    }

    @Test
    @DisplayName("无效事件不能直接 ACK，应交给重试和死信处理")
    void rejectsInvalidEvent() {
        assertThrows(IllegalArgumentException.class, () -> consumer.consume(null));
        assertThrows(IllegalArgumentException.class, () -> consumer.consume(new ProductChangedEvent()));

        verifyNoInteractions(redisCacheService);
        verify(redisCacheService, never()).delete("product:detail:null");
    }

    @Test
    @DisplayName("缓存删除失败时向 Rabbit 监听器抛出异常以触发重试")
    void propagatesCacheEvictionFailure() {
        doThrow(new IllegalStateException("Redis unavailable"))
                .when(redisCacheService).deleteOrThrow("product:detail:7");

        assertThrows(IllegalStateException.class,
                () -> consumer.consume(ProductChangedEvent.of(7L, ProductChangedEvent.REASON_STOCK_DEDUCTED)));
    }

    @Test
    @DisplayName("重复投递时再次删除缓存，删除不存在的键仍视为成功")
    void repeatedDeliveryIsIdempotent() {
        ProductChangedEvent event = ProductChangedEvent.of(7L, ProductChangedEvent.REASON_STOCK_DEDUCTED);

        consumer.consume(event);
        consumer.consume(event);

        verify(redisCacheService, org.mockito.Mockito.times(2)).deleteOrThrow("product:detail:7");
        verify(redisCacheService, org.mockito.Mockito.times(2)).deleteByPatternOrThrow("product:hot:*");
    }

    @Test
    @DisplayName("榜单缓存删除失败时也不能 ACK")
    void propagatesHotCacheEvictionFailure() {
        doThrow(new IllegalStateException("Redis unavailable"))
                .when(redisCacheService).deleteByPatternOrThrow("product:hot:*");

        assertThrows(IllegalStateException.class,
                () -> consumer.consume(ProductChangedEvent.of(7L, ProductChangedEvent.REASON_STOCK_DEDUCTED)));
    }
}
