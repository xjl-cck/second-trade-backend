package org.example.secondhandtradingplatform.product.controller;

import org.example.secondhandtradingplatform.common.cache.RedisCacheService;
import org.example.secondhandtradingplatform.common.exception.BizException;
import org.example.secondhandtradingplatform.product.service.ProductService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class ProductControllerTest {

    private final ProductService service = mock(ProductService.class);
    private final RedisCacheService cache = mock(RedisCacheService.class);
    private final ProductController controller = new ProductController(service, cache, 120);

    @Test
    void invalidIdDoesNotConsumeRateLimit() {
        assertEquals(400, assertThrows(BizException.class,
                () -> controller.getDetail(-1L, new MockHttpServletRequest())).getCode());
        verifyNoInteractions(cache, service);
    }

    @Test
    void excessiveRequestsAreRejectedBeforeService() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.1");
        when(cache.withinLimit("product:detail:rate:192.0.2.1", 120, Duration.ofMinutes(1)))
                .thenReturn(false);
        assertEquals(429, assertThrows(BizException.class,
                () -> controller.getDetail(9L, request)).getCode());
        verifyNoInteractions(service);
    }
}
