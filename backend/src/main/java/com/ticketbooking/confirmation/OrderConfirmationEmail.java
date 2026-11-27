package com.ticketbooking.confirmation;

import com.ticketbooking.order.OrderView;
import com.ticketbooking.order.Orders;
import com.ticketbooking.ticket.TicketView;
import com.ticketbooking.ticket.Tickets;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;

/**
 * Writes the Order Confirmation of a Paid Order (glossary): a plain-text email to the Customer's
 * Account email listing the Order's Tickets by seat and Ticket reference, with a link to
 * "My tickets". It never carries a Ticket code: only "My tickets" shows the QR that proves a
 * Ticket.
 */
@Component
class OrderConfirmationEmail {

    private static final DateTimeFormatter SHOW_TIME =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH);

    private final JdbcClient jdbc;
    private final Orders orders;
    private final Tickets tickets;
    private final String from;
    private final String myTicketsUrl;

    OrderConfirmationEmail(JdbcClient jdbc, Orders orders, Tickets tickets,
                           @Value("${ticket-booking.order-confirmation.from}") String from,
                           @Value("${ticket-booking.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.orders = orders;
        this.tickets = tickets;
        this.from = from;
        this.myTicketsUrl = publicUrl.replaceAll("/+$", "") + "/tickets";
    }

    /** The Order Confirmation of the Paid Order {@code order}. */
    SimpleMailMessage write(long order) {
        Recipient recipient = jdbc.sql("""
                        select o.customer_id, a.email, a.full_name
                        from customer_order o join account a on a.id = o.customer_id
                        where o.id = ?""")
                .param(order)
                .query((rs, row) -> new Recipient(rs.getLong("customer_id"), rs.getString("email"),
                        rs.getString("full_name")))
                .single();
        OrderView paid = orders.find(recipient.customer(), order).orElseThrow();
        List<TicketView> issued = tickets.ofOrder(order);

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient.email());
        message.setSubject("Your tickets for " + paid.show().eventName());
        message.setText(text(recipient, paid, issued));
        return message;
    }

    private String text(Recipient recipient, OrderView order, List<TicketView> issued) {
        OrderView.ShowRef show = order.show();
        ZoneId zone = ZoneId.of(show.venueTimeZone());
        StringBuilder text = new StringBuilder()
                .append("Hello ").append(recipient.fullName()).append(",\n\n")
                .append("Thank you for your booking. Order ").append(order.id()).append(" is paid.\n\n")
                .append(show.eventName()).append('\n')
                .append(show.venueName()).append(", ").append(SHOW_TIME.format(show.startsAt().atZone(zone)))
                .append(" (").append(show.venueTimeZone()).append(")\n\n")
                .append("Your Tickets:\n");
        for (TicketView ticket : issued) {
            text.append("  Seat ").append(ticket.seatLabel())
                    .append(" (").append(category(ticket)).append(")")
                    .append(", Ticket reference ").append(ticket.reference()).append('\n');
        }
        return text
                .append("\nTotal paid: ").append(dong(order.total())).append("\n\n")
                .append("Open \"My tickets\" to show each Ticket's QR code: ").append(myTicketsUrl).append("\n\n")
                .append("A Ticket reference is only for talking about a Ticket; the QR code in \"My tickets\" ")
                .append("is what proves it.\n")
                .toString();
    }

    private static String category(TicketView ticket) {
        String name = ticket.category().name();
        return name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
    }

    /** Whole dong as the browser app shows them, e.g. {@code 400,000 ₫}. */
    private static String dong(long amount) {
        return NumberFormat.getIntegerInstance(Locale.US).format(amount) + " ₫";
    }

    private record Recipient(long customer, String email, String fullName) {
    }
}
