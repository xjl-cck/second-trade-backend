package org.example.secondhandtradingplatform.common.exception;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GlobalExceptionHandlerRateLimitTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void rateLimitUsesHttp429() {
        var response = handler.handleBizException(new BizException(ErrorCode.TOO_MANY_REQUESTS));
        assertEquals(429, response.getStatusCode().value());
        assertEquals(429, response.getBody().getCode());
    }

    @Test
    void otherBusinessErrorsKeepExistingHttpStatus() {
        assertEquals(200, handler.handleBizException(new BizException(ErrorCode.NOT_FOUND))
                .getStatusCode().value());
    }
}
