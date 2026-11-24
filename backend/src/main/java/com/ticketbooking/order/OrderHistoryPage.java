package com.ticketbooking.order;

import com.ticketbooking.order.OrderView.OrderStatus;
import com.ticketbooking.order.OrderView.ShowRef;
import java.time.Instant;
import java.util.List;

/**
 * One page of a Customer's Order history, newest first: {@code items} are the Orders on page
 * {@code page} (from 0) of {@code totalPages}, at most {@code size} of them, out of
 * {@code totalItems} matching Orders.
 *
 * <p>Every {@code status} is judged by the server Clock at {@code serverTime}: a Pending Order is
 * Expired from its deadline on, whether or not anything has touched it since.
 */
public record OrderHistoryPage(List<OrderSummary> items, int page, int size, long totalItems, long totalPages,
                               Instant serverTime) {

    /**
     * One Order as its owner's history lists it. It was created at {@code createdAt}; a Paid Order
     * was paid at {@code paidAt}, a Cancelled one was cancelled at {@code cancelledAt}, and an
     * Expired one expired at its {@code deadline}. {@code paidAt} is null unless the Order is Paid;
     * {@code cancelledAt} is null unless it is Cancelled, and also for Orders cancelled before
     * cancellation times were recorded. {@code total} is in whole dong.
     */
    public record OrderSummary(long id, OrderStatus status, Instant createdAt, Instant deadline, Instant paidAt,
                               Instant cancelledAt, ShowRef show, int seatCount, long total) {
    }
}
