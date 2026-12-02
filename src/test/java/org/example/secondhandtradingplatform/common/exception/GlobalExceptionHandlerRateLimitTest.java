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
    void standardBusinessErrorsUseHttpStatusAndCustomCodeDoesNot() {
        for (ErrorCode code : new ErrorCode[]{ErrorCode.PARAM_ERROR, ErrorCode.UNAUTHORIZED,
                ErrorCode.FORBIDDEN, ErrorCode.NOT_FOUND, ErrorCode.IDEMPOTENCY_CONFLICT}) {
            var response = handler.handleBizException(new BizException(code));
            assertEquals(code.getCode(), response.getStatusCode().value());
            assertEquals(code.getCode(), response.getBody().getCode());
        }
        var custom = handler.handleBizException(new BizException(ErrorCode.BUSINESS_ERROR));
        assertEquals(200, custom.getStatusCode().value());
        assertEquals(5000, custom.getBody().getCode());
    }
}
