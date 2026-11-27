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
                return jdbc.sql("""
                                insert into account (email, password_hash, role, full_name, created_at)
                                values (?, 'unused', 'CUSTOMER', 'Racer', now())""")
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
                    jdbc.sql("update show_seat set status = 'SOLD' where id = (select min(id) from show_seat)").update();
                }))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Every Sold ShowSeat has exactly one Ticket");
    }

    private long racedCustomers() {
        return jdbc.sql("select count(*) from account where email = ?").param(RACED_EMAIL).query(Long.class).single();
    }
}
