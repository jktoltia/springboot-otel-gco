package com.example.demo;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.Tags;
import org.springframework.web.bind.annotation.*;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Demo endpoints that emit custom business metrics via Micrometer.
 * Micrometer's OTLP registry pushes these straight to Grafana Alloy,
 * which forwards them on to Google Cloud Observability.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final MeterRegistry registry;
    private final Counter ordersCreated;
    private final Counter ordersFailed;
    private final AtomicInteger pendingOrders = new AtomicInteger(0);

    public OrderController(MeterRegistry registry) {
        this.registry = registry;

        this.ordersCreated = Counter.builder("orders.created.total")
                .description("Total number of orders successfully created")
                .register(registry);

        this.ordersFailed = Counter.builder("orders.failed.total")
                .description("Total number of order creation failures")
                .register(registry);

        // Gauge: current pending order count (business-level backlog indicator)
        registry.gauge("orders.pending", Tags.empty(), pendingOrders);
    }

    @PostMapping
    public String createOrder() {
        return Timer.builder("orders.create.duration")
                .description("Time taken to process an order creation request")
                .register(registry)
                .record(() -> {
                    pendingOrders.incrementAndGet();
                    try {
                        // simulate variable processing time
                        Thread.sleep(ThreadLocalRandom.current().nextInt(50, 300));

                        // simulate an occasional failure (~10%)
                        if (ThreadLocalRandom.current().nextInt(100) < 10) {
                            ordersFailed.increment();
                            throw new RuntimeException("Simulated downstream failure");
                        }

                        ordersCreated.increment();
                        return "order created";
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    } finally {
                        pendingOrders.decrementAndGet();
                    }
                });
    }

    @GetMapping("/health-check")
    public String healthCheck() {
        return "ok";
    }
}
