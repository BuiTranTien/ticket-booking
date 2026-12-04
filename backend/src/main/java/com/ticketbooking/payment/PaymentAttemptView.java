package com.ticketbooking.payment;

import com.ticketbooking.order.OrderView;
import com.ticketbooking.ticket.TicketView;
import java.util.List;

/**
 * A Payment Attempt as its owner sees it: the Payment Gateway it is paid through, the full locked
 * total it pays, its Order in its current state (with the countdown to the Order's deadline while it
 * is pending) and, once the attempt has succeeded, the Tickets it issued. The payment screen is
 * drawn from this, as its gateway requires.
 */
record PaymentAttemptView(long id, AttemptStatus status, PaymentGateway.Kind gateway, long amount, OrderView order,
                          List<TicketView> tickets) {

    enum AttemptStatus {
        OPEN,
        SUCCEEDED,
        FAILED,
        REJECTED
    }
}
