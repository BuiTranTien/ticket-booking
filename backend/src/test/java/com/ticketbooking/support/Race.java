package com.ticketbooking.support;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * Runs race cases the way docs/verification-cases.md prescribes: {@value #REPETITIONS}
 * repetitions, each on freshly seeded data, in which {@value #THREADS} contenders are released
 * together by a start barrier. The shared SQL invariants are asserted after every repetition.
 * Assert outcomes and invariants, never which contender ran first.
 */
public final class Race {

    public static final int THREADS = 10;
    public static final int REPETITIONS = 20;
    private static final long TIMEOUT_SECONDS = 30;

    private final FreshDatabase freshDatabase;
    private final SqlInvariants invariants;

    Race(FreshDatabase freshDatabase, SqlInvariants invariants) {
        this.freshDatabase = freshDatabase;
        this.invariants = invariants;
    }

    /** Runs {@code body} once per repetition: arrange, {@link Repetition#run race}, then assert. */
    public void repeat(Consumer<Repetition> body) {
        for (int i = 0; i < REPETITIONS; i++) {
            freshDatabase.reset();
            body.accept(new Repetition(i));
            invariants.assertSatisfied();
        }
    }

    /** One work item run concurrently by every contender; {@code index} is 0 to {@value #THREADS} - 1. */
    @FunctionalInterface
    public interface Contender<T> {
        T compete(int index) throws Exception;
    }

    /** What every contender returned or threw, in contender order. */
    public record Outcomes<T>(List<T> successes, List<Throwable> failures) {
    }

    public static final class Repetition {

        private final int number;

        private Repetition(int number) {
            this.number = number;
        }

        /** The repetition's position, 0 to {@value #REPETITIONS} - 1. */
        public int number() {
            return number;
        }

        public <T> Outcomes<T> run(Contender<T> contender) {
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(THREADS);
            try {
                List<Future<T>> futures = new ArrayList<>();
                for (int i = 0; i < THREADS; i++) {
                    int index = i;
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        start.await();
                        return contender.compete(index);
                    }));
                }
                if (!ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Contenders did not reach the start barrier");
                }
                start.countDown();
                return collect(futures);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while racing", e);
            } finally {
                executor.shutdownNow();
            }
        }

        private static <T> Outcomes<T> collect(List<Future<T>> futures) throws InterruptedException {
            List<T> successes = new ArrayList<>();
            List<Throwable> failures = new ArrayList<>();
            for (Future<T> future : futures) {
                try {
                    successes.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    failures.add(e.getCause());
                } catch (TimeoutException e) {
                    throw new IllegalStateException("A contender did not finish; possible deadlock", e);
                }
            }
            return new Outcomes<>(successes, failures);
        }
    }
}
