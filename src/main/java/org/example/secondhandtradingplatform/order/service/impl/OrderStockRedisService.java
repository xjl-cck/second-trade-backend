package org.example.secondhandtradingplatform.order.service.impl;

import org.example.secondhandtradingplatform.order.entity.TradeOrder;
import org.example.secondhandtradingplatform.order.mapper.TradeOrderMapper;
import org.example.secondhandtradingplatform.product.entity.Product;
import org.example.secondhandtradingplatform.product.mapper.ProductMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class OrderStockRedisService {
    private static final String PREFIX = "order:stock:";
    private static final String RESERVATION_PREFIX = "order:stock:reservation:";
    private static final String PENDING_KEY = "order:stock:pending";
    private static final long TTL_SECONDS = 60;
    private static final DefaultRedisScript<String> RESERVE = new DefaultRedisScript<>("""
            local value = redis.call('GET', KEYS[1])
            if not value then return 'MISSING' end
            local colon = string.find(value, ':')
            local generation = string.sub(value, 1, colon - 1)
            local stock = tonumber(string.sub(value, colon + 1))
            local quantity = tonumber(ARGV[1])
            if stock < quantity then return 'SOLD_OUT' end
            local recorded = redis.pcall('HSET', KEYS[2], 'generation', generation,
                'quantity', ARGV[1], 'productId', ARGV[4])
            if type(recorded) == 'table' then return recorded end
            local indexed = redis.pcall('ZADD', KEYS[3], ARGV[5], ARGV[3])
            if type(indexed) == 'table' then
                redis.call('DEL', KEYS[2])
                return indexed
            end
            local deducted = redis.pcall('SET', KEYS[1], generation .. ':' .. (stock - quantity), 'EX', ARGV[2])
            if type(deducted) == 'table' and deducted.err then
                redis.call('ZREM', KEYS[3], ARGV[3])
                redis.call('DEL', KEYS[2])
                return deducted
            end
            return ARGV[3]
            """, String.class);
    private static final DefaultRedisScript<Long> INITIALIZE = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1]) == 0 then
                redis.call('SET', KEYS[1], ARGV[1] .. ':' .. ARGV[2], 'EX', ARGV[3])
            end
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> RESTORE = new DefaultRedisScript<>("""
            local generation = redis.call('HGET', KEYS[2], 'generation')
            if not generation then
                redis.call('ZREM', KEYS[3], ARGV[1])
                return 0
            end
            local value = redis.call('GET', KEYS[1])
            if value then
                local colon = string.find(value, ':')
                if string.sub(value, 1, colon - 1) == generation then
                    redis.call('SET', KEYS[1], generation .. ':' ..
                        (tonumber(string.sub(value, colon + 1)) + tonumber(redis.call('HGET', KEYS[2], 'quantity'))),
                        'EX', ARGV[2])
                end
            end
            redis.call('DEL', KEYS[2])
            redis.call('ZREM', KEYS[3], ARGV[1])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> CONFIRM = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            redis.call('ZREM', KEYS[2], ARGV[1])
            return 1
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ProductMapper productMapper;
    private final TradeOrderMapper tradeOrderMapper;

    public OrderStockRedisService(StringRedisTemplate redisTemplate, ProductMapper productMapper,
                                  TradeOrderMapper tradeOrderMapper) {
        this.redisTemplate = redisTemplate;
        this.productMapper = productMapper;
        this.tradeOrderMapper = tradeOrderMapper;
    }

    /** Returns a unique reservation ID, or null when there is not enough stock. */
    public String reserve(Long productId, int quantity, String orderNo) {
        String key = PREFIX + productId;
        String result = reserveOnce(key, orderNo, productId, quantity);
        if ("MISSING".equals(result)) {
            Product product = productMapper.selectById(productId);
            if (product == null) {
                return null;
            }
            redisTemplate.execute(INITIALIZE, List.of(key), java.util.UUID.randomUUID().toString(),
                    String.valueOf(product.getStock() == null ? 0 : product.getStock()), String.valueOf(TTL_SECONDS));
            result = reserveOnce(key, orderNo, productId, quantity);
        }
        return "SOLD_OUT".equals(result) || "MISSING".equals(result) ? null : result;
    }

    private String reserveOnce(String stockKey, String reservationId, Long productId, int quantity) {
        return redisTemplate.execute(RESERVE,
                List.of(stockKey, RESERVATION_PREFIX + reservationId, PENDING_KEY),
                String.valueOf(quantity), String.valueOf(TTL_SECONDS), reservationId,
                productId.toString(), String.valueOf(Instant.now().toEpochMilli()));
    }

    /** A reservation can restore stock at most once, even if Redis applied the script but lost its response. */
    public void restore(Long productId, String reservationId, int quantity) {
        redisTemplate.execute(RESTORE, List.of(PREFIX + productId, RESERVATION_PREFIX + reservationId, PENDING_KEY),
                reservationId, String.valueOf(TTL_SECONDS));
    }

    public void confirm(String reservationId) {
        redisTemplate.execute(CONFIRM, List.of(RESERVATION_PREFIX + reservationId, PENDING_KEY), reservationId);
    }

    public Set<String> pendingBefore(Instant deadline, long limit) {
        return redisTemplate.opsForZSet().rangeByScore(PENDING_KEY, 0, deadline.toEpochMilli(), 0, limit);
    }

    /** Locking the product row waits for an in-flight order transaction before checking its outcome. */
    @Transactional(rollbackFor = Exception.class)
    public void reconcile(String reservationId) {
        Map<Object, Object> reservation = redisTemplate.opsForHash().entries(RESERVATION_PREFIX + reservationId);
        if (reservation.isEmpty()) {
            confirm(reservationId);
            return;
        }
        Long productId = Long.valueOf(reservation.get("productId").toString());
        productMapper.selectByIdForUpdate(productId);
        TradeOrder order = tradeOrderMapper.selectByOrderNoForUpdate(reservationId);
        if (order != null && productId.equals(order.getProductId())) {
            confirm(reservationId);
        } else {
            restore(productId, reservationId, Integer.parseInt(reservation.get("quantity").toString()));
        }
    }

    public void invalidate(Long productId) {
        redisTemplate.delete(PREFIX + productId);
    }
}
