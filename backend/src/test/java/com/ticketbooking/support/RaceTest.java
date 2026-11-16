package com.ticketbooking.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
class RaceTest {

    private static final String RACED_EMAIL = "race@example.test";

    @Autowired
    Race race;

    @Autowired
    JdbcClient jdbc;

    @Test
    void ten_threads_race_on_fresh_data_in_each_of_twenty_repetitions() {
        Set<Thread> threadsSeen = ConcurrentHashMap.newKeySet();
        int[] repetitions = {0};

        race.repeat(repetition -> {
            repetitions[0]++;
            assertThat(racedCustomers()).as("every repetition starts from fresh data").isZero();

            Race.Outcomes<Integer> outcomes = repetition.run(contender -> {
                threadsSeen.add(Thread.currentThread());
                return jdbc.sql("insert into customer (email) values (?)")
                        .param(RACED_EMAIL).update();
            });

            assertThat(outcomes.successes()).hasSize(1);
            assertThat(outcomes.failures()).hasSize(9).allMatch(DuplicateKeyException.class::isInstance);
            assertThat(racedCustomers()).isEqualTo(1);
        });

        assertThat(repetitions[0]).isEqualTo(Race.REPETITIONS);
        assertThat(threadsSeen).hasSizeGreaterThanOrEqualTo(Race.THREADS);
    }

    @Test
    void sql_invariants_are_checked_after_every_repetition() {
        assertThatThrownBy(() -> race.repeat(repetition -> {
                    repetition.run(contender -> contender);
                    jdbc.sql("""
                            insert into venue (name) values ('V');
                            insert into seat (venue_id, label, category) select id, 'A1', 'STANDARD' from venue;
                            insert into event (name) values ('E');
                            insert into show (event_id, venue_id, starts_at) select e.id, v.id, '2030-02-01T19:00:00Z' from event e, venue v;
                            insert into show_seat (show_id, seat_id, price, status)
                            select s.id, st.id, 1, 'SOLD' from show s, seat st""").update();
                }))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Every Sold ShowSeat has exactly one Ticket");
    }

    private long racedCustomers() {
        return jdbc.sql("select count(*) from customer where email = ?").param(RACED_EMAIL).query(Long.class).single();
    }
}
