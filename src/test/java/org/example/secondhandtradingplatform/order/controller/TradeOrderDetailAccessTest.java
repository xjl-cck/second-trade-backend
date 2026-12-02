package org.example.secondhandtradingplatform.order.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.example.secondhandtradingplatform.address.service.ShippingAddressService;
import org.example.secondhandtradingplatform.common.cache.RedisCacheService;
import org.example.secondhandtradingplatform.common.exception.GlobalExceptionHandler;
import org.example.secondhandtradingplatform.order.entity.TradeOrder;
import org.example.secondhandtradingplatform.order.mapper.TradeOrderMapper;
import org.example.secondhandtradingplatform.order.message.OrderClosePublisher;
import org.example.secondhandtradingplatform.order.message.OrderEventPublisher;
import org.example.secondhandtradingplatform.order.returnrequest.service.ReturnRequestService;
import org.example.secondhandtradingplatform.order.service.impl.OrderStockRedisService;
import org.example.secondhandtradingplatform.order.service.impl.TradeOrderServiceImpl;
import org.example.secondhandtradingplatform.product.mapper.ProductMapper;
import org.example.secondhandtradingplatform.product.message.ProductEventPublisher;
import org.example.secondhandtradingplatform.security.AccountStatusChecker;
import org.example.secondhandtradingplatform.security.JwtAuthInterceptor;
import org.example.secondhandtradingplatform.security.JwtUtil;
import org.example.secondhandtradingplatform.user.entity.SysUser;
import org.example.secondhandtradingplatform.user.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TradeOrderDetailAccessTest {

    private final TradeOrderMapper mapper = mock(TradeOrderMapper.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        JwtUtil jwt = mock(JwtUtil.class);
        AccountStatusChecker accounts = mock(AccountStatusChecker.class);
        when(jwt.parseUserId("buyer")).thenReturn(1L);
        when(jwt.parseUserId("seller")).thenReturn(2L);
        when(jwt.parseUserId("stranger")).thenReturn(3L);
        for (long userId = 1; userId <= 3; userId++) {
            when(accounts.requireActive(userId)).thenReturn(new SysUser());
        }
        var service = new TradeOrderServiceImpl(mapper, mock(ProductMapper.class), mock(SysUserMapper.class),
                mock(RedisCacheService.class), mock(OrderEventPublisher.class), mock(OrderClosePublisher.class),
                mock(ShippingAddressService.class), mock(ReturnRequestService.class),
                mock(ProductEventPublisher.class), mock(OrderStockRedisService.class));
        mvc = MockMvcBuilders.standaloneSetup(new TradeOrderController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addInterceptors(new JwtAuthInterceptor(jwt, accounts)).build();
    }

    @Test
    void buyerAndSellerCanViewTheirOrder() throws Exception {
        TradeOrder order = new TradeOrder();
        order.setId(10L);
        order.setBuyerId(1L);
        order.setSellerId(2L);
        when(mapper.selectByIdForUser(10L, 1L)).thenReturn(order);
        when(mapper.selectByIdForUser(10L, 2L)).thenReturn(order);

        for (String token : new String[]{"buyer", "seller"}) {
            MvcResult result = mvc.perform(get("/api/orders/10").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk()).andReturn();
            JsonNode body = objectMapper.readTree(result.getResponse().getContentAsByteArray());
            assertEquals(10L, body.path("data").path("id").asLong());
        }
        verify(mapper).selectByIdForUser(10L, 1L);
        verify(mapper).selectByIdForUser(10L, 2L);
        verify(mapper, never()).selectById(anyLong());
    }

    @Test
    void strangersOrderAndMissingOrderHaveIdentical404Responses() throws Exception {
        MvcResult stranger = mvc.perform(get("/api/orders/10")
                        .header("Authorization", "Bearer stranger"))
                .andExpect(status().isNotFound()).andReturn();
        MvcResult missing = mvc.perform(get("/api/orders/999")
                        .header("Authorization", "Bearer stranger"))
                .andExpect(status().isNotFound()).andReturn();

        assertArrayEquals(stranger.getResponse().getContentAsByteArray(),
                missing.getResponse().getContentAsByteArray());
        JsonNode body = objectMapper.readTree(stranger.getResponse().getContentAsByteArray());
        assertEquals(404, body.path("code").asInt());
        assertEquals("订单不存在", body.path("msg").asText());
        verify(mapper).selectByIdForUser(10L, 3L);
        verify(mapper).selectByIdForUser(999L, 3L);
        verify(mapper, never()).selectById(anyLong());
    }

    @Test
    void anonymousRequestGetsHttp401WithoutDatabaseAccess() throws Exception {
        MvcResult result = mvc.perform(get("/api/orders/10"))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals(401, objectMapper.readTree(result.getResponse().getContentAsByteArray())
                .path("code").asInt());
        verifyNoInteractions(mapper);
    }
}
