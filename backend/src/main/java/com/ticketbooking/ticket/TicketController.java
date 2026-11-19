package com.ticketbooking.ticket;

import com.ticketbooking.identity.SignedInCustomer;
import com.ticketbooking.order.OrderView;
import com.ticketbooking.order.Orders;
import com.ticketbooking.shared.web.NotFound;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in Customer's Tickets. An Order is looked up by its id and the session's Customer
 * together, so another Customer's is Not Found.
 */
@RestController
@SecurityRequirement(name = "bearer")
class TicketController {

    private final Orders orders;
    private final Tickets tickets;

    TicketController(Orders orders, Tickets tickets) {
        this.orders = orders;
        this.tickets = tickets;
    }

    @GetMapping("/api/orders/{orderId}/tickets")
    @Operation(summary = "The Tickets issued for one of the signed-in Customer's Orders, in seat-map order; none unless it is Paid")
    OrderTickets ofOrder(@PathVariable long orderId, @AuthenticationPrincipal SignedInCustomer customer) {
        OrderView order = orders.find(customer.id(), orderId).orElseThrow(NotFound::new);
        return new OrderTickets(order, tickets.ofOrder(orderId));
    }

    @GetMapping("/api/tickets")
    @Operation(summary = "My tickets: the signed-in Customer's own Tickets grouped by Show and Order, newest first, without Ticket codes")
    MyTickets mine(@AuthenticationPrincipal SignedInCustomer customer) {
        return tickets.ofCustomer(customer.id());
    }

    @GetMapping("/api/tickets/{ticketId}")
    @Operation(summary = "One of the signed-in Customer's Tickets with its secret Ticket code, for the browser to draw as its QR")
    OwnedTicket ticket(@PathVariable long ticketId, @AuthenticationPrincipal SignedInCustomer customer) {
        return tickets.find(customer.id(), ticketId).orElseThrow(NotFound::new);
    }

    /** An Order with the Tickets issued when it was paid. */
    record OrderTickets(OrderView order, List<TicketView> tickets) {
    }
}
