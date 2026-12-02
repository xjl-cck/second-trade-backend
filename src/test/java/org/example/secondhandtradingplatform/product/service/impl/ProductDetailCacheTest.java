package org.example.secondhandtradingplatform.product.service.impl;

import org.example.secondhandtradingplatform.category.mapper.CategoryMapper;
import org.example.secondhandtradingplatform.common.cache.RedisCacheService;
import org.example.secondhandtradingplatform.common.exception.BizException;
import org.example.secondhandtradingplatform.order.service.impl.OrderStockRedisService;
import org.example.secondhandtradingplatform.product.dto.ProductCreateRequest;
import org.example.secondhandtradingplatform.product.dto.ProductResponse;
import org.example.secondhandtradingplatform.product.entity.Product;
import org.example.secondhandtradingplatform.product.mapper.ProductImageMapper;
import org.example.secondhandtradingplatform.product.mapper.ProductMapper;
import org.example.secondhandtradingplatform.security.UserContext;
import org.example.secondhandtradingplatform.user.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ProductDetailCacheTest {

    private final ProductMapper productMapper = mock(ProductMapper.class);
    private final CategoryMapper categoryMapper = mock(CategoryMapper.class);
    private final RedisCacheService cache = mock(RedisCacheService.class);
    private final ProductServiceImpl service = new ProductServiceImpl(
            productMapper, mock(ProductImageMapper.class), categoryMapper, mock(SysUserMapper.class),
            mock(ObjectProvider.class), cache, mock(ProductSearchIndex.class),
            mock(OrderStockRedisService.class), Runnable::run, 300, 30, 60, 86400, "uploads");

    @AfterEach
    void cleanUp() {
        UserContext.clear();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void invalidIdNeverReachesCacheOrDatabase() {
        BizException exception = assertThrows(BizException.class, () -> service.getDetail(0L));
        assertEquals(400, exception.getCode());
        verifyNoInteractions(cache, productMapper);
    }

    @Test
    void missingProductGetsShortLivedMarker() {
        BizException exception = assertThrows(BizException.class, () -> service.getDetail(9L));
        assertEquals(404, exception.getCode());
        verify(productMapper).selectById(9L);
        verify(cache).set("product:detail:missing:9", "1", Duration.ofSeconds(30));
    }

    @Test
    void missingMarkerSkipsDatabase() {
        when(cache.get("product:detail:missing:9", String.class)).thenReturn("1");
        assertThrows(BizException.class, () -> service.getDetail(9L));
        verifyNoInteractions(productMapper);
        verify(cache, never()).set(any(), any(), any());
    }

    @Test
    void existingDetailStillUsesNormalCache() {
        ProductResponse response = new ProductResponse();
        response.setId(9L);
        response.setStatus(2);
        response.setBrowseCount(0);
        when(cache.get("product:detail:9", ProductResponse.class)).thenReturn(response);
        assertEquals(9L, service.getDetail(9L).getId());
        verifyNoInteractions(productMapper);
        verify(cache, never()).get("product:detail:missing:9", String.class);
    }

    @Test
    void newlyPublishedIdEvictsMissingMarkerAfterCommit() {
        UserContext.setUserId(1L);
        var category = new org.example.secondhandtradingplatform.category.entity.Category();
        category.setStatus(1);
        when(categoryMapper.selectById(2L)).thenReturn(category);
        doAnswer(invocation -> {
            invocation.<Product>getArgument(0).setId(9L);
            return 1;
        }).when(productMapper).insert(any(Product.class));
        ProductCreateRequest request = new ProductCreateRequest();
        request.setCategoryId(2L);
        request.setTitle("test");
        request.setDraft(true);
        TransactionSynchronizationManager.initSynchronization();

        service.publish(request);
        verify(cache, never()).delete("product:detail:missing:9");
        for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
            synchronization.afterCommit();
        }
        verify(cache).delete("product:detail:missing:9");
    }

    @Test
    void draftWithoutContactPhoneCannotBeSubmittedForReview() {
        UserContext.setUserId(1L);
        Product product = new Product();
        product.setSellerId(1L);
        product.setStatus(0);
        when(productMapper.selectById(9L)).thenReturn(product);

        BizException exception = assertThrows(BizException.class, () -> service.submitForReview(9L));
        assertEquals(400, exception.getCode());
        verify(productMapper, never()).updateById(any(Product.class));
    }

    @Test
    void draftWithoutDescriptionCannotBeSubmittedForReview() {
        UserContext.setUserId(1L);
        Product product = new Product();
        product.setSellerId(1L);
        product.setStatus(0);
        product.setContactPhone("13800138000");
        when(productMapper.selectById(9L)).thenReturn(product);

        BizException exception = assertThrows(BizException.class, () -> service.submitForReview(9L));
        assertEquals(400, exception.getCode());
        verify(productMapper, never()).updateById(any(Product.class));
    }
}
