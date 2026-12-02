package org.example.secondhandtradingplatform.order.service.impl;

import org.example.secondhandtradingplatform.address.service.ShippingAddressService;
import org.example.secondhandtradingplatform.common.cache.RedisCacheService;
import org.example.secondhandtradingplatform.common.exception.BizException;
import org.example.secondhandtradingplatform.common.exception.ErrorCode;
import org.example.secondhandtradingplatform.order.dto.OrderCreateRequest;
import org.example.secondhandtradingplatform.order.dto.OrderResponse;
import org.example.secondhandtradingplatform.order.entity.TradeOrder;
import org.example.secondhandtradingplatform.order.mapper.TradeOrderMapper;
import org.example.secondhandtradingplatform.order.message.OrderClosePublisher;
import org.example.secondhandtradingplatform.order.message.OrderEventPublisher;
import org.example.secondhandtradingplatform.order.returnrequest.service.ReturnRequestService;
import org.example.secondhandtradingplatform.product.entity.Product;
import org.example.secondhandtradingplatform.product.mapper.ProductMapper;
import org.example.secondhandtradingplatform.product.message.ProductEventPublisher;
import org.example.secondhandtradingplatform.security.UserContext;
import org.example.secondhandtradingplatform.user.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TradeOrderServiceImplTest {

    private static final Long BUYER_ID = 1L;
    private static final Long SELLER_ID = 2L;
    private static final String IDEMPOTENCY_KEY = "key-1";

    private TradeOrderMapper tradeOrderMapper;
    private ProductMapper productMapper;
    private SysUserMapper sysUserMapper;
    private RedisCacheService redisCacheService;
    private OrderStockRedisService orderStockRedisService;
    private ShippingAddressService shippingAddressService;
    private ReturnRequestService returnRequestService;
    private OrderEventPublisher orderEventPublisher;
    private OrderClosePublisher orderClosePublisher;
    private ProductEventPublisher productEventPublisher;
    private TradeOrderServiceImpl tradeOrderService;

    @BeforeEach
    void setUp() {
        tradeOrderMapper = mock(TradeOrderMapper.class);
        productMapper = mock(ProductMapper.class);
        sysUserMapper = mock(SysUserMapper.class);
        redisCacheService = mock(RedisCacheService.class);
        orderStockRedisService = mock(OrderStockRedisService.class);
        shippingAddressService = mock(ShippingAddressService.class);
        returnRequestService = mock(ReturnRequestService.class);
        orderEventPublisher = mock(OrderEventPublisher.class);
        orderClosePublisher = mock(OrderClosePublisher.class);
        productEventPublisher = mock(ProductEventPublisher.class);
        tradeOrderService = new TradeOrderServiceImpl(
                tradeOrderMapper,
                productMapper,
                sysUserMapper,
                redisCacheService,
                orderEventPublisher,
                orderClosePublisher,
                shippingAddressService,
                returnRequestService,
                productEventPublisher,
                orderStockRedisService
        );
        UserContext.setUserId(BUYER_ID);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("同一幂等号、相同参数重放时返回首次创建的订单")
    void replayWithSameParametersReturnsOriginalOrder() {
        TradeOrder existingOrder = existingOrder(100L, 10L, 1, null);
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKey(BUYER_ID, IDEMPOTENCY_KEY))
                .thenReturn(existingOrder);

        OrderResponse response = tradeOrderService.create(request(10L, 1, null));

        assertEquals(100L, response.getId());
        assertEquals("SH100", response.getOrderNo());
        verify(tradeOrderMapper, never()).insert(any(TradeOrder.class));
        verifyNoInteractions(redisCacheService);
        verify(orderStockRedisService).reserve(eq(10L), eq(1), anyString());
    }

    @Test
    @DisplayName("同一幂等号、换成商品 B 时明确拒绝，不返回商品 A 的订单")
    void sameKeyWithDifferentProductIsRejected() {
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKey(BUYER_ID, IDEMPOTENCY_KEY))
                .thenReturn(existingOrder(100L, 10L, 1, null));

        BizException exception = assertThrows(BizException.class,
                () -> tradeOrderService.create(request(11L, 1, null)));

        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT.getCode(), exception.getCode());
        assertTrue(exception.getMessage().contains("SH100"));
        assertTrue(exception.getMessage().contains("商品 10 变为 11"));
        verify(tradeOrderMapper, never()).insert(any(TradeOrder.class));
        // 缺货回查幂等订单，不会白白占用商品锁
        verifyNoInteractions(redisCacheService);
    }

    @Test
    @DisplayName("同一幂等号、数量不同时明确拒绝")
    void sameKeyWithDifferentQuantityIsRejected() {
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKey(BUYER_ID, IDEMPOTENCY_KEY))
                .thenReturn(existingOrder(100L, 10L, 1, null));

        BizException exception = assertThrows(BizException.class,
                () -> tradeOrderService.create(request(10L, 3, null)));

        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT.getCode(), exception.getCode());
        assertTrue(exception.getMessage().contains("数量 1 变为 3"));
        verify(tradeOrderMapper, never()).insert(any(TradeOrder.class));
    }

    @Test
    @DisplayName("同一幂等号、收货地址不同时明确拒绝")
    void sameKeyWithDifferentAddressIsRejected() {
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKey(BUYER_ID, IDEMPOTENCY_KEY))
                .thenReturn(existingOrder(100L, 10L, 1, 5L));

        BizException exception = assertThrows(BizException.class,
                () -> tradeOrderService.create(request(10L, 1, 6L)));

        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT.getCode(), exception.getCode());
        assertTrue(exception.getMessage().contains("收货地址 5 变为 6"));
        verify(tradeOrderMapper, never()).insert(any(TradeOrder.class));
    }

    @Test
    @DisplayName("并发下唯一约束兜底：参数一致则返回已提交的订单，不报错")
    void duplicateKeyRaceWithSameParametersReturnsCommittedOrder() {
        stubSuccessfulCreatePath(11L);

        TradeOrder concurrentOrder = existingOrder(200L, 11L, 1, null);
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKeyForUpdate(BUYER_ID, IDEMPOTENCY_KEY))
                .thenReturn(concurrentOrder);

        OrderResponse response = tradeOrderService.create(request(11L, 1, null));

        assertEquals(200L, response.getId());
        verify(productMapper, never()).updateById(any(Product.class));
        verify(orderStockRedisService).restore(11L, "generation", 1);
    }

    @Test
    @DisplayName("并发下唯一约束兜底：参数不一致则拒绝，不再返回别人的订单")
    void duplicateKeyRaceWithDifferentParametersIsRejected() {
        stubSuccessfulCreatePath(11L);

        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKeyForUpdate(BUYER_ID, IDEMPOTENCY_KEY))
                .thenReturn(existingOrder(200L, 10L, 1, null));

        BizException exception = assertThrows(BizException.class,
                () -> tradeOrderService.create(request(11L, 1, null)));

        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT.getCode(), exception.getCode());
        assertTrue(exception.getMessage().contains("商品 10 变为 11"));
        verify(productMapper, never()).updateById(any(Product.class));
        verify(orderStockRedisService).restore(11L, "generation", 1);
    }

    @Test
    @DisplayName("Redis 库存不足时不进入商品数据库加锁读")
    void soldOutBeforeDatabaseStockLock() {
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKey(BUYER_ID, IDEMPOTENCY_KEY)).thenReturn(null);
        BizException exception = assertThrows(BizException.class, () -> tradeOrderService.create(request(10L, 1, null)));
        assertEquals(ErrorCode.BUSINESS_ERROR.getCode(), exception.getCode());
        verify(productMapper, never()).selectByIdForUpdate(anyLong());
        verify(redisCacheService, never()).tryLock(anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("抢商品锁失败时回补本次 Redis 预扣")
    void lockFailureRestoresReservation() {
        when(orderStockRedisService.reserve(eq(10L), eq(2), anyString())).thenReturn("reservation");
        assertThrows(BizException.class, () -> tradeOrderService.create(request(10L, 2, null)));
        verify(orderStockRedisService).restore(10L, "reservation", 2);
        verify(productMapper, never()).selectByIdForUpdate(anyLong());
    }

    @Test
    @DisplayName("事务回滚后才回补 Redis 预扣")
    void rollbackRestoresReservationAfterTransaction() {
        when(orderStockRedisService.reserve(eq(10L), eq(1), anyString())).thenReturn("reservation");
        when(redisCacheService.tryLock(anyString(), any(Duration.class))).thenReturn("lock-token");
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(onSaleProduct(10L));
        TransactionSynchronizationManager.initSynchronization();
        try {
            tradeOrderService.create(request(10L, 1, null));
            verify(orderStockRedisService, never()).restore(10L, "reservation", 1);
            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verify(orderStockRedisService).restore(10L, "reservation", 1);
            verify(redisCacheService).unlock("lock:order:product:10", "lock-token");
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("数据库扣库存失败后回补 Redis 预留")
    void databaseStockUpdateFailureRestoresReservation() {
        when(orderStockRedisService.reserve(eq(10L), eq(1), anyString())).thenReturn("reservation");
        when(redisCacheService.tryLock(anyString(), any(Duration.class))).thenReturn("lock-token");
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(onSaleProduct(10L));
        doThrow(new IllegalStateException("database unavailable")).when(productMapper).updateById(any(Product.class));

        assertThrows(IllegalStateException.class, () -> tradeOrderService.create(request(10L, 1, null)));

        verify(orderStockRedisService).restore(10L, "reservation", 1);
        verify(redisCacheService).unlock("lock:order:product:10", "lock-token");
    }

    @Test
    @DisplayName("数据库事务提交后核销预留，不回补 Redis 库存")
    void committedOrderConfirmsReservation() {
        when(orderStockRedisService.reserve(eq(10L), eq(1), anyString())).thenReturn("reservation");
        when(redisCacheService.tryLock(anyString(), any(Duration.class))).thenReturn("lock-token");
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(onSaleProduct(10L));
        TransactionSynchronizationManager.initSynchronization();
        try {
            tradeOrderService.create(request(10L, 1, null));
            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
            }
            verify(orderStockRedisService).confirm("reservation");
            verify(orderStockRedisService, never()).restore(10L, "reservation", 1);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("Redis 补偿暂时失败时保留数据库的原始错误")
    void failedCompensationDoesNotMaskDatabaseError() {
        when(orderStockRedisService.reserve(eq(10L), eq(1), anyString())).thenReturn("reservation");
        when(redisCacheService.tryLock(anyString(), any(Duration.class))).thenReturn("lock-token");
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(onSaleProduct(10L));
        doThrow(new IllegalStateException("database unavailable")).when(productMapper).updateById(any(Product.class));
        doThrow(new IllegalStateException("redis unavailable"))
                .when(orderStockRedisService).restore(10L, "reservation", 1);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> tradeOrderService.create(request(10L, 1, null)));

        assertEquals("database unavailable", error.getMessage());
        verify(redisCacheService).unlock("lock:order:product:10", "lock-token");
    }

    @Test
    @DisplayName("取消订单 CAS 失败时不恢复库存、不发布取消事件")
    void cancelRaceDoesNotRestoreStock() {
        TradeOrder order = existingOrder(300L, 10L, 1, null);
        when(tradeOrderMapper.selectByIdForUserForUpdate(300L, BUYER_ID)).thenReturn(order);
        when(tradeOrderMapper.cancelIfStatus(300L, 0, 2, null)).thenReturn(0);

        BizException exception = assertThrows(BizException.class,
                () -> tradeOrderService.cancel(300L, null));

        assertEquals(ErrorCode.BUSINESS_ERROR.getCode(), exception.getCode());
        verify(productMapper, never()).selectByIdForUpdate(anyLong());
        verify(productMapper, never()).updateById(any(Product.class));
        verifyNoInteractions(orderEventPublisher);
    }

    @Test
    void nonParticipantGetsSameNotFoundForDetailAndLockedActions() {
        for (Runnable action : new Runnable[]{
                () -> tradeOrderService.getDetail(300L),
                () -> tradeOrderService.confirm(300L),
                () -> tradeOrderService.finish(300L),
                () -> tradeOrderService.cancel(300L, null)}) {
            BizException error = assertThrows(BizException.class, action::run);
            assertEquals(ErrorCode.NOT_FOUND.getCode(), error.getCode());
            assertEquals("订单不存在", error.getMessage());
        }
        verify(tradeOrderMapper).selectByIdForUser(300L, BUYER_ID);
        verify(tradeOrderMapper, times(3)).selectByIdForUserForUpdate(300L, BUYER_ID);
        verify(tradeOrderMapper, never()).selectById(300L);
        verifyNoInteractions(productMapper);
    }

    @Test
    @DisplayName("超时订单 CAS 成功时进入关单中并写入关单命令")
    void markClosingPublishesCommandAfterCas() {
        LocalDateTime deadline = LocalDateTime.now();
        when(tradeOrderMapper.markClosingIfExpired(300L, 0, 4, deadline)).thenReturn(1);

        assertTrue(tradeOrderService.markClosing(300L, deadline));

        verify(orderClosePublisher).publish(300L);
    }

    @Test
    @DisplayName("超时订单 CAS 失败时不写入关单命令")
    void markClosingDoesNotPublishWhenCasFails() {
        LocalDateTime deadline = LocalDateTime.now();
        when(tradeOrderMapper.markClosingIfExpired(300L, 0, 4, deadline)).thenReturn(0);

        assertFalse(tradeOrderService.markClosing(300L, deadline));

        verifyNoInteractions(orderClosePublisher);
    }

    @Test
    @DisplayName("完成关单 CAS 失败时不恢复库存")
    void completeClosingRaceDoesNotRestoreStock() {
        TradeOrder order = existingOrder(300L, 10L, 1, null);
        order.setStatus(4);
        when(tradeOrderMapper.selectById(300L)).thenReturn(order);
        when(tradeOrderMapper.cancelIfStatus(300L, 4, 2, "超时未支付，系统自动关闭")).thenReturn(0);

        assertFalse(tradeOrderService.completeClosing(300L));

        verify(productMapper, never()).selectByIdForUpdate(anyLong());
        verify(productMapper, never()).updateById(any(Product.class));
        verifyNoInteractions(orderEventPublisher);
    }

    @Test
    @DisplayName("完成关单 CAS 成功后恢复库存并重新上架商品")
    void completeClosingRestoresStockOnlyAfterCasWins() {
        TradeOrder order = existingOrder(300L, 10L, 1, null);
        order.setStatus(4);
        Product product = onSaleProduct(10L);
        product.setStock(0);
        product.setStatus(4);
        when(tradeOrderMapper.selectById(300L)).thenReturn(order);
        when(tradeOrderMapper.cancelIfStatus(300L, 4, 2, "超时未支付，系统自动关闭")).thenReturn(1);
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(product);

        assertTrue(tradeOrderService.completeClosing(300L));

        assertEquals(1, product.getStock());
        assertEquals(2, product.getStatus());
        verify(productMapper).updateById(product);
        verify(orderEventPublisher).publish(any());
    }

    @Test
    @DisplayName("支付成功可以把关单中订单推进为已成交")
    void paymentCanWinFromClosingState() {
        TradeOrder order = existingOrder(300L, 10L, 1, null);
        order.setStatus(4);
        Product product = onSaleProduct(10L);
        when(tradeOrderMapper.selectByOrderNoForUpdate("SH300")).thenReturn(order);
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(product);
        when(productMapper.selectById(10L)).thenReturn(product);

        OrderResponse response = tradeOrderService.paySuccess("SH300", new BigDecimal("10.00"));

        assertEquals(1, response.getStatus());
        verify(tradeOrderMapper).updateById(order);
    }

    @Test
    @DisplayName("商品已被前一笔订单置为已售出时，后续订单的支付仍能成交")
    void paymentStillWorksWhenProductSoldOutByAnotherOrder() {
        // 库存 2 件：A、B 各下一单，下单时库存已扣到 0 但商品仍是"上架中"；
        // A 支付后商品被置为"已售出"，B 支付时不能再被这个状态挡住（否则钱收了单不成交）。
        TradeOrder order = existingOrder(300L, 10L, 1, null);
        order.setStatus(0);
        Product product = onSaleProduct(10L);
        product.setStock(0);
        product.setStatus(4);
        when(tradeOrderMapper.selectByOrderNoForUpdate("SH300")).thenReturn(order);
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(product);
        when(productMapper.selectById(10L)).thenReturn(product);

        OrderResponse response = tradeOrderService.paySuccess("SH300", new BigDecimal("10.00"));

        assertEquals(1, response.getStatus());
        verify(tradeOrderMapper).updateById(order);
    }

    @Test
    @DisplayName("商品已下架时仍然拒绝成交")
    void paymentRejectedWhenProductOffShelf() {
        TradeOrder order = existingOrder(300L, 10L, 1, null);
        order.setStatus(0);
        Product product = onSaleProduct(10L);
        product.setStatus(3);
        when(tradeOrderMapper.selectByOrderNoForUpdate("SH300")).thenReturn(order);
        when(productMapper.selectByIdForUpdate(10L)).thenReturn(product);

        assertThrows(BizException.class,
                () -> tradeOrderService.paySuccess("SH300", new BigDecimal("10.00")));
        verify(tradeOrderMapper, never()).updateById(any(TradeOrder.class));
    }

    private void stubSuccessfulCreatePath(Long productId) {
        Product product = onSaleProduct(productId);
        when(tradeOrderMapper.selectByBuyerIdAndIdempotencyKey(BUYER_ID, IDEMPOTENCY_KEY)).thenReturn(null);
        when(redisCacheService.tryLock(anyString(), any(Duration.class))).thenReturn("lock-token");
        when(orderStockRedisService.reserve(eq(productId), eq(1), anyString())).thenReturn("generation");
        when(productMapper.selectByIdForUpdate(productId)).thenReturn(product);
        doThrow(new DuplicateKeyException("uk_trade_order_buyer_idempotency"))
                .when(tradeOrderMapper).insert(any(TradeOrder.class));
        when(productMapper.selectById(anyLong())).thenReturn(product);
        when(sysUserMapper.selectById(anyLong())).thenReturn(null);
        when(returnRequestService.findByOrderId(anyLong())).thenReturn(null);
    }

    private Product onSaleProduct(Long productId) {
        Product product = new Product();
        product.setId(productId);
        product.setSellerId(SELLER_ID);
        product.setTitle("测试商品" + productId);
        product.setPrice(new BigDecimal("10.00"));
        product.setStock(5);
        product.setStatus(2);
        product.setDeliveryMethod(1);
        product.setLocation("图书馆门口");
        return product;
    }

    private TradeOrder existingOrder(Long orderId, Long productId, Integer quantity, Long addressId) {
        TradeOrder order = new TradeOrder();
        order.setId(orderId);
        order.setOrderNo("SH" + orderId);
        order.setBuyerId(BUYER_ID);
        order.setSellerId(SELLER_ID);
        order.setProductId(productId);
        order.setQuantity(quantity);
        order.setAddressId(addressId);
        order.setIdempotencyKey(IDEMPOTENCY_KEY);
        order.setAmount(new BigDecimal("10.00"));
        order.setStatus(0);
        return order;
    }

    private OrderCreateRequest request(Long productId, Integer quantity, Long addressId) {
        OrderCreateRequest request = new OrderCreateRequest();
        request.setProductId(productId);
        request.setQuantity(quantity);
        request.setAddressId(addressId);
        request.setIdempotencyKey(IDEMPOTENCY_KEY);
        return request;
    }
}
