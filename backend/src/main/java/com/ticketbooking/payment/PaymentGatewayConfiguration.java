package com.ticketbooking.payment;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Picks the Payment Gateway once, at startup (ADR 0010), as the image store is picked (ADR 0009):
 * the mock gateway unless another gateway's settings are present. VNPay will be that other gateway
 * (#59), used only when its settings are present; until then nothing needs configuring, and the
 * tests and the browser demo always use the mock gateway.
 */
@Configuration(proxyBeanMethods = false)
class PaymentGatewayConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayConfiguration.class);

    @Bean
    PaymentGateway paymentGateway(Environment environment) {
        return switch (chosen(environment)) {
            case MOCK -> {
                LOG.info("Payment Attempts are paid through the mock gateway: the Customer chooses each outcome");
                yield () -> PaymentGateway.Kind.MOCK;
            }
        };
    }

    /** The gateway the configuration picks; the mock gateway is the only one so far. */
    static PaymentGateway.Kind chosen(Environment environment) {
        return PaymentGateway.Kind.MOCK;
    }

    /**
     * Matches while the mock gateway is picked, so that what only the mock gateway offers, such as
     * taking an outcome from the browser, exists only then.
     */
    static final class MockGatewayChosen implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return chosen(context.getEnvironment()) == PaymentGateway.Kind.MOCK;
        }
    }
}
