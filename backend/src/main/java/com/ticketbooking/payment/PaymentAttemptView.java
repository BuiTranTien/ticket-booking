package com.ticketbooking.payment;

import com.ticketbooking.order.OrderView;
import com.ticketbooking.ticket.TicketView;
import java.util.List;

/**
 * A Payment Attempt as its owner sees it: the full locked total it pays, its Order in its current
 * state (with the countdown to the Order's deadline while it is pending) and, once the attempt has
 * succeeded, the Tickets it issued. The mock gateway screen is drawn from this.
 */
record PaymentAttemptView(long id, AttemptStatus status, long amount, OrderView order, List<TicketView> tickets) {

    enum AttemptStatus {
        OPEN,
        SUCCEEDED,
        FAILED,
        REJECTED
    }
}
