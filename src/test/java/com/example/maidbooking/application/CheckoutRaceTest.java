package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.promo.Coupon;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAddressRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;

/**
 * Several checkouts of one customer at the same moment, each with its own Idempotency-Key: a one-use coupon is used
 * once and a second Pass is never sold, however the requests interleave. There are enough professionals for every
 * checkout, so only the customer's own checkout lock stands between them.
 */
class CheckoutRaceTest {

    private static final int AT_ONCE = 8;

    private TestApp app;
    private CartService cart;
    private ExecutorService threads;
    private final Principal customer = new Principal("cust-race", Role.CUSTOMER, null, "session-race");
    private final Principal admin = new Principal("admin-1", Role.ADMIN, null, "session-admin");
    private String home;

    @BeforeEach
    void setUp() {
        app = new TestApp();
        AuditTrail audit = new AuditTrail(new InMemoryAuditLog(), app.clock);
        AddressService addresses = new AddressService(new InMemoryAddressRepository(), app.locks, audit, app.clock);
        cart = new CartService(app.catalogue, app.maids, app.availability, addresses, new InMemoryAccountRepository(),
                app.bookingService, app.rules, app.promos, app.clock, Fixtures.IST, new CartService.Limits(8, 240));
        home = addresses.add(customer, new AddressService.Details(AddressLabel.HOME, "Flat 1", null, "Indiranagar",
                null, "bengaluru", "560038", null, null)).id();
        for (int i = 0; i < AT_ONCE; i++) {
            app.add(Fixtures.maid().name("Pro " + i).skills(Skill.CLEANING).rating(4.5).build());
        }
        threads = Executors.newFixedThreadPool(AT_ONCE);
    }

    @AfterEach
    void tearDown() {
        threads.shutdownNow();
    }

    /** Runs {@code task} {@link #AT_ONCE} times, all released together; each result or what it threw. */
    private <T> List<Object> allAtOnce(Callable<T> task) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Object>> results = new ArrayList<>();
        for (int i = 0; i < AT_ONCE; i++) {
            results.add(threads.submit(() -> {
                go.await();
                try {
                    return task.call();
                } catch (RuntimeException refused) {
                    return refused;
                }
            }));
        }
        go.countDown();
        List<Object> outcomes = new ArrayList<>();
        for (Future<Object> result : results) {
            outcomes.add(result.get());
        }
        return outcomes;
    }

    @RepeatedTest(5)
    void aOneUseCouponIsUsedOnceHoweverManyCheckoutsRace() throws Exception {
        app.promos.saveCoupon(admin, new PromoService.CouponDraft("ONCE", "Test offer", null, Coupon.Kind.FLAT, 10,
                null, 0, null, null, false, 1, true));

        List<Object> outcomes = allAtOnce(() -> cart.book(customer, new CartService.BookRequest(home, "bengaluru",
                List.of(new CartService.Item("sweeping-mopping", null)), CartService.Mode.SCHEDULED,
                Fixtures.ist("2027-01-05T10:00"), BigDecimal.ZERO, null, "ONCE", null, null), null).value());

        assertThat(outcomes.stream().filter(Booking.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> !(o instanceof Booking)))
                .allSatisfy(o -> assertThat(o).isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.fieldErrors()).containsKey("coupon")));
    }

    @RepeatedTest(5)
    void twoPassesAreNeverSoldUnderDifferentKeys() throws Exception {
        int[] key = {0};
        List<Object> outcomes = allAtOnce(() -> {
            String mine;
            synchronized (key) {
                mine = "pass-" + key[0]++;
            }
            return app.promos.buyPass(customer, PaymentMethod.UPI, Map.of("vpa", "maidondemand.demo@okbank"),
                    new IdempotencyKey(mine));
        });

        assertThat(outcomes.stream().filter(Idempotent.class::isInstance)).hasSize(1);
        assertThat(outcomes.stream().filter(o -> !(o instanceof Idempotent)))
                .allSatisfy(o -> assertThat(o).isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo("PASS_ALREADY_ACTIVE")));
        assertThat(app.gateway.chargesExecuted()).isEqualTo(1);
    }
}
