package org.example.secondhandtradingplatform.order.job;

import org.example.secondhandtradingplatform.order.service.impl.OrderStockRedisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;

@Component
public class OrderStockCompensationJob {
    private static final Logger log = LoggerFactory.getLogger(OrderStockCompensationJob.class);
    private final OrderStockRedisService stockRedisService;

    public OrderStockCompensationJob(OrderStockRedisService stockRedisService) {
        this.stockRedisService = stockRedisService;
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 10000)
    public void retryPending() {
        Set<String> pending;
        try {
            pending = stockRedisService.pendingBefore(Instant.now().minus(2, ChronoUnit.MINUTES), 50);
        } catch (RuntimeException exception) {
            log.warn("Failed to scan pending order stock reservations; retrying next round", exception);
            return;
        }
        if (pending == null) {
            return;
        }
        for (String reservationId : pending) {
            try {
                stockRedisService.reconcile(reservationId);
            } catch (RuntimeException exception) {
                log.warn("Failed to reconcile order stock reservation {}, retrying next round", reservationId, exception);
            }
        }
    }
}
