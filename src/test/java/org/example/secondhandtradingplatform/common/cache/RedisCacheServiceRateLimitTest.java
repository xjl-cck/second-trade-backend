package org.example.secondhandtradingplatform.common.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RedisCacheServiceRateLimitTest {

    private final StringRedisTemplate template = mock(StringRedisTemplate.class);
    private final RedisCacheService cache = new RedisCacheService(template, new ObjectMapper());

    @Test
    void rejectsRequestsBeyondWindowLimit() {
        when(template.execute(any(DefaultRedisScript.class), eq(List.of("detail:ip")), eq("60")))
                .thenReturn(120L, 121L);
        assertTrue(cache.withinLimit("detail:ip", 120, Duration.ofMinutes(1)));
        assertFalse(cache.withinLimit("detail:ip", 120, Duration.ofMinutes(1)));
    }

    @Test
    void cacheOutageDoesNotBlockDetails() {
        when(template.execute(any(DefaultRedisScript.class), eq(List.of("detail:ip")), eq("60")))
                .thenThrow(new IllegalStateException("Redis unavailable"));
        assertTrue(cache.withinLimit("detail:ip", 120, Duration.ofMinutes(1)));
    }
}
