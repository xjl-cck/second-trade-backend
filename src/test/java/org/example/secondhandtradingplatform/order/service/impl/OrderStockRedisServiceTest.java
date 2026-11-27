package org.example.secondhandtradingplatform.order.service.impl;

import org.example.secondhandtradingplatform.order.entity.TradeOrder;
import org.example.secondhandtradingplatform.order.mapper.TradeOrderMapper;
import org.example.secondhandtradingplatform.product.entity.Product;
import org.example.secondhandtradingplatform.product.mapper.ProductMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderStockRedisServiceTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ProductMapper products = mock(ProductMapper.class);
    private final TradeOrderMapper orders = mock(TradeOrderMapper.class);
    private final OrderStockRedisService service = new OrderStockRedisService(redis, products, orders);

    @Test
    void soldOutDoesNotReadProductDatabase() {
        when(redis.execute(any(RedisScript.class), any(List.class), eq("2"), eq("60"),
                eq("SH1"), eq("10"), any(String.class)))
                .thenReturn("SOLD_OUT");

        assertNull(service.reserve(10L, 2, "SH1"));
        verify(products, never()).selectById(10L);
    }

    @Test
    void missingCacheInitializesFromDatabaseThenReserves() {
        Product product = new Product();
        product.setStock(3);
        when(products.selectById(10L)).thenReturn(product);
        when(redis.execute(any(RedisScript.class), any(List.class), eq("2"), eq("60"),
                eq("SH1"), eq("10"), any(String.class)))
                .thenReturn("MISSING", "reservation");

        assertEquals("reservation", service.reserve(10L, 2, "SH1"));
        verify(redis).execute(any(RedisScript.class), eq(List.of("order:stock:10")), any(String.class), eq("3"), eq("60"));
    }

    @Test
    void restoreUsesUniqueReservationId() {
        service.restore(10L, "reservation", 2);

        verify(redis).execute(any(RedisScript.class),
                eq(List.of("order:stock:10", "order:stock:reservation:reservation", "order:stock:pending")),
                eq("reservation"), eq("60"));
    }

    @Test
    void retryConfirmsAlreadyCommittedOrderWithoutRestoringStock() {
        HashOperations<String, Object, Object> hashes = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashes);
        when(hashes.entries("order:stock:reservation:reservation")).thenReturn(Map.of(
                "productId", "10", "quantity", "2"));
        TradeOrder order = new TradeOrder();
        order.setProductId(10L);
        when(orders.selectByOrderNoForUpdate("reservation")).thenReturn(order);

        service.reconcile("reservation");

        verify(products).selectByIdForUpdate(10L);
        verify(redis).execute(any(RedisScript.class),
                eq(List.of("order:stock:reservation:reservation", "order:stock:pending")), eq("reservation"));
        verify(redis, never()).execute(any(RedisScript.class),
                eq(List.of("order:stock:10", "order:stock:reservation:reservation", "order:stock:pending")),
                any(String.class), any(String.class));
    }

    @Test
    void retryRestoresUncommittedReservation() {
        HashOperations<String, Object, Object> hashes = mock(HashOperations.class);
        when(redis.opsForHash()).thenReturn(hashes);
        when(hashes.entries("order:stock:reservation:reservation")).thenReturn(Map.of(
                "productId", "10", "quantity", "2"));

        service.reconcile("reservation");

        verify(products).selectByIdForUpdate(10L);
        verify(redis).execute(any(RedisScript.class),
                eq(List.of("order:stock:10", "order:stock:reservation:reservation", "order:stock:pending")),
                eq("reservation"), eq("60"));
    }

    @Test
    void pendingScanIsBounded() {
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        Instant deadline = Instant.ofEpochMilli(123000);
        when(zset.rangeByScore("order:stock:pending", 0, 123000, 0, 50)).thenReturn(Set.of("reservation"));

        assertEquals(Set.of("reservation"), service.pendingBefore(deadline, 50));
    }
}
