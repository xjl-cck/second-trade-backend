package org.example.secondhandtradingplatform.order.job;

import org.example.secondhandtradingplatform.order.service.impl.OrderStockRedisService;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderStockCompensationJobTest {
    @Test
    void failedReservationIsRetriedNextRound() {
        OrderStockRedisService service = mock(OrderStockRedisService.class);
        when(service.pendingBefore(any(Instant.class), eq(50L))).thenReturn(Set.of("reservation"));
        doThrow(new IllegalStateException("redis unavailable")).doNothing()
                .when(service).reconcile("reservation");
        OrderStockCompensationJob job = new OrderStockCompensationJob(service);

        job.retryPending();
        job.retryPending();

        verify(service, org.mockito.Mockito.times(2)).reconcile("reservation");
    }
}
