package com.ticketbooking.confirmation;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs {@link OrderConfirmationSender} in the background every {@code poll-interval}, waiting that
 * long after each run ends. Tests disable it with
 * {@code ticket-booking.order-confirmation.schedule.enabled=false} and run the sender themselves.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnBooleanProperty(name = "ticket-booking.order-confirmation.schedule.enabled", matchIfMissing = true)
class OrderConfirmationSchedule {

    private final OrderConfirmationSender sender;

    OrderConfirmationSchedule(OrderConfirmationSender sender) {
        this.sender = sender;
    }

    @Scheduled(fixedDelayString = "${ticket-booking.order-confirmation.schedule.poll-interval}")
    void sendDue() {
        sender.sendDue();
    }
}
