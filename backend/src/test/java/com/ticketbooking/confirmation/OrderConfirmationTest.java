package com.ticketbooking.confirmation;

import static com.ticketbooking.support.SeedCatalogue.EVENT_1;
import static com.ticketbooking.support.SeedCatalogue.VENUE_A;
import static com.ticketbooking.support.TestCustomers.CUSTOMER_1;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketbooking.support.ApiClient.ApiResponse;
import com.ticketbooking.support.Bookings;
import com.ticketbooking.support.BrowserSession;
import com.ticketbooking.support.FreshDatabase;
import com.ticketbooking.support.IntegrationTest;
import com.ticketbooking.support.Mailbox;
import com.ticketbooking.support.Mailbox.Message;
import com.ticketbooking.support.MutableClock;
import com.ticketbooking.support.TestCustomers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/**
 * The Order Confirmation (glossary, ADR 0008): paying an Order over HTTP queues one email in the
 * outbox, which the background sender delivers to the Customer's Account email over real SMTP.
 */
@IntegrationTest
class OrderConfirmationTest {

    @Autowired
    TestCustomers customers;

    @Autowired
    FreshDatabase freshDatabase;

    @Autowired
    OrderConfirmationSender sender;

    @Autowired
    Mailbox mailbox;

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    long show;

    @BeforeEach
    void startFromFreshData() {
        freshDatabase.reset();
        show = jdbc.sql("""
                        select s.id from show s join event e on e.id = s.event_id join venue v on v.id = s.venue_id
                        where e.name = ? and v.name = ?""")
                .params(EVENT_1, VENUE_A).query(Long.class).single();
    }

    @Test
    void a_successful_payment_sends_one_order_confirmation_with_the_ticket_references_and_no_ticket_codes() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "C3");
        ApiResponse paid = pay(customer, order);
        assertThat(paid.status()).isEqualTo(200);

        sender.sendDue();

        List<Message> messages = mailbox.messages();
        assertThat(messages).hasSize(1);
        Message confirmation = messages.getFirst();
        assertThat(confirmation.to()).containsExactly(CUSTOMER_1.email());
        assertThat(confirmation.subject()).contains(EVENT_1);
        assertThat(confirmation.text())
                .contains("Order " + order, EVENT_1, VENUE_A, "400,000 ₫", "http://localhost:8081/tickets");
        List<JsonNode> tickets = paid.body().get("tickets").valueStream().toList();
        assertThat(tickets).hasSize(2);
        for (JsonNode ticket : tickets) {
            assertThat(confirmation.text()).contains(ticket.get("reference").asString(),
                    ticket.get("seatLabel").asString());
            String code = customer.get("/api/tickets/" + ticket.get("id").asLong()).body().get("code").asString();
            assertThat(confirmation.text()).as("never a Ticket code").doesNotContain(code);
        }
        assertThat(storedConfirmations(order)).containsExactly("SENT 1");
    }

    @Test
    void confirming_the_same_payment_again_queues_no_second_email() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1");
        long attempt = startPayment(customer, order);
        assertThat(confirm(customer, attempt, "SUCCESS").status()).isEqualTo(200);
        sender.sendDue();

        assertThat(confirm(customer, attempt, "SUCCESS").status()).as("the repeat").isEqualTo(200);
        sender.sendDue();

        assertThat(mailbox.messages()).hasSize(1);
        assertThat(storedConfirmations(order)).containsExactly("SENT 1");
    }

    @Test
    void a_failed_payment_sends_nothing_and_its_successful_retry_sends_one_email() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1");

        assertThat(confirm(customer, startPayment(customer, order), "FAILURE").status()).isEqualTo(200);
        sender.sendDue();

        assertThat(mailbox.messages()).isEmpty();
        assertThat(storedConfirmations(order)).isEmpty();

        assertThat(pay(customer, order).status()).as("the retry").isEqualTo(200);
        sender.sendDue();

        assertThat(mailbox.messages()).hasSize(1);
        assertThat(storedConfirmations(order)).containsExactly("SENT 1");
    }

    @Test
    void a_payment_rejected_after_the_deadline_sends_nothing() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1");
        long attempt = startPayment(customer, order);
        clock.advance(Bookings.HOLD_DURATION);

        ApiResponse late = confirm(customer, attempt, "SUCCESS");
        sender.sendDue();

        assertThat(late.status()).isEqualTo(409);
        assertThat(late.body().get("reason").asString()).isEqualTo("PAYMENT_REJECTED");
        assertThat(mailbox.messages()).isEmpty();
        assertThat(storedConfirmations(order)).isEmpty();
    }

    @Test
    void a_successful_confirmation_that_rolls_back_sends_nothing() {
        BrowserSession customer = customers.signIn(CUSTOMER_1);
        long order = order(customer, "A1", "A2");
        long attempt = startPayment(customer, order);
        // The fault strikes at the Order's second Ticket, so the transaction fails after the
        // Order was made Paid and before the confirmation commits.
        jdbc.sql("""
                        create or replace function inject_ticket_fault() returns trigger language plpgsql as $$
                        begin
                            if exists (select 1 from ticket where order_id = new.order_id) then
                                raise exception 'Injected fault while issuing Tickets';
                            end if;
                            return new;
                        end $$""")
                .update();
        jdbc.sql("""
                        create trigger inject_ticket_fault before insert on ticket
                        for each row execute function inject_ticket_fault()""")
                .update();
        ApiResponse faulted;
        try {
            faulted = confirm(customer, attempt, "SUCCESS");
        } finally {
            jdbc.sql("drop function inject_ticket_fault() cascade").update();
        }
        sender.sendDue();

        assertThat(faulted.status()).isEqualTo(500);
        assertThat(mailbox.messages()).isEmpty();
        assertThat(storedConfirmations(order)).isEmpty();
    }

    // --- helpers -------------------------------------------------------------------------------

    /** Each Order's outbox rows as "status attempts". */
    private List<String> storedConfirmations(long order) {
        return jdbc.sql("select status || ' ' || attempts from order_confirmation_outbox where order_id = ?")
                .param(order).query(String.class).list();
    }

    /** Starts paying the Order and confirms success on the mock gateway. */
    private ApiResponse pay(BrowserSession customer, long order) {
        return confirm(customer, startPayment(customer, order), "SUCCESS");
    }

    private long startPayment(BrowserSession customer, long order) {
        ApiResponse attempt = customer.post("/api/orders/" + order + "/payment-attempts", null);
        assertThat(attempt.status()).as("starting to pay").isEqualTo(201);
        return attempt.body().get("id").asLong();
    }

    private ApiResponse confirm(BrowserSession customer, long attempt, String outcome) {
        return customer.post("/api/payment-attempts/" + attempt + "/confirm", Map.of("outcome", outcome));
    }

    /** Holds these seats of Event 1 at Venue A, checks them out and returns the Pending Order's id. */
    private long order(BrowserSession customer, String... labels) {
        ApiResponse hold = customer.post("/api/holds", Map.of("requestId", UUID.randomUUID().toString(),
                "showSeatIds", List.of(labels).stream().map(this::showSeatId).toList()));
        assertThat(hold.status()).as("acquiring %s", List.of(labels)).isEqualTo(201);
        ApiResponse order = customer.post("/api/orders",
                Map.of("holdId", hold.body().get("id").asLong(), "revision", hold.body().get("revision").asInt()));
        assertThat(order.status()).as("checking out").isEqualTo(201);
        return order.body().get("id").asLong();
    }

    private long showSeatId(String label) {
        return jdbc.sql("""
                        select ss.id from show_seat ss join seat st on st.id = ss.seat_id
                        where ss.show_id = ? and st.label = ?""")
                .params(show, label).query(Long.class).single();
    }
}
