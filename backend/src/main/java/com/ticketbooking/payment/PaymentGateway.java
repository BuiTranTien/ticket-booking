package com.ticketbooking.payment;

/**
 * The Payment Gateway new Payment Attempts are paid through (ADR 0010), picked once, at startup,
 * by {@link PaymentGatewayConfiguration}. Each attempt records the gateway it was started on, and
 * only that gateway may report its outcome, which {@link Payments#settle} records by the same rules
 * whichever gateway reported it.
 */
interface PaymentGateway {

    /** Which gateway this is; recorded on each attempt and shown to the browser. */
    Kind kind();

    enum Kind {
        /** The Customer chooses the outcome in the browser, and no money is collected. */
        MOCK
    }
}
