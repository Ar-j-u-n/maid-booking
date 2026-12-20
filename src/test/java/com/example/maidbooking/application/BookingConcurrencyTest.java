package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.SlotUnavailableException;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class BookingConcurrencyTest {

    private final TestApp app = new TestApp();

    /** All threads are released at once; each returns true if its booking went through. */
    private List<Boolean> runAtOnce(List<Callable<Boolean>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (Callable<Boolean> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return task.call();
                }));
            }
            ready.await(5, TimeUnit.SECONDS);
            go.countDown();
            List<Boolean> results = new ArrayList<>();
            for (Future<Boolean> future : futures) {
                results.add(future.get(10, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Callable<Boolean> attempt(Maid maid, Instant start, Duration length) {
        return () -> {
            try {
                app.bookingService.book(BookingRequest.scheduled(maid.id(), "cust", Skill.CLEANING,
                        start, start.plus(length)));
                return true;
            } catch (SlotUnavailableException e) {
                return false;
            }
        };
    }

    @RepeatedTest(5)
    void exactlyOneOfManySimultaneousOverlappingBookingsWins() throws Exception {
        Maid asha = app.add(maid().build());
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            // 2-hour slots starting 10:00..10:50: every pair overlaps
            Instant start = Fixtures.ist("2027-01-05T10:00").plus(Duration.ofMinutes(10L * (i % 6)));
            tasks.add(attempt(asha, start, Duration.ofHours(2)));
        }

        List<Boolean> results = runAtOnce(tasks);

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(1);
        assertThat(app.bookings.findActiveSlots(asha.id(), slot("2027-01-05T08:00", "2027-01-05T20:00"), app.clock.instant())).hasSize(1);
    }

    @Test
    void locksArePerMaidSoEachMaidGetsExactlyOneWinner() throws Exception {
        Maid asha = app.add(maid().build());
        Maid bina = app.add(maid().name("Bina").build());
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(attempt(i % 2 == 0 ? asha : bina, Fixtures.ist("2027-01-05T10:00"), Duration.ofHours(2)));
        }

        List<Boolean> results = runAtOnce(tasks);

        assertThat(results).filteredOn(Boolean::booleanValue).hasSize(2);
    }

    @Test
    void simultaneousNonOverlappingBookingsAllSucceed() throws Exception {
        Maid asha = app.add(maid().build());
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int hour = 8; hour < 20; hour++) {
            tasks.add(attempt(asha, Fixtures.ist("2027-01-05T08:00").plus(Duration.ofHours(hour - 8L)), Duration.ofHours(1)));
        }

        List<Boolean> results = runAtOnce(tasks);

        assertThat(results).containsOnly(true).hasSize(12);
    }
}
