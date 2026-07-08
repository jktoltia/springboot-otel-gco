package com.example.demo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Fires a synthetic order-creation request every couple of seconds so the
 * dashboard has live data to show without needing manual curl commands.
 * Remove this in a real application - it exists purely for this demo.
 */
@Component
@Configuration
@EnableScheduling
class LoadGenerator {

    private final OrderController orderController;

    LoadGenerator(OrderController orderController) {
        this.orderController = orderController;
    }

    @Scheduled(fixedRate = 2000)
    void generateTraffic() {
        try {
            orderController.createOrder();
        } catch (Exception ignored) {
            // failures are expected ~10% of the time by design, metrics capture it
        }
    }
}
