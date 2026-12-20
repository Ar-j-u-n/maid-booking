package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.MaidBookingApplication;
import com.example.maidbooking.application.AuthService;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.TokenCodec;
import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.account.Session;
import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.photo.PhotoStamp;
import com.example.maidbooking.domain.photo.VisitPhoto;
import com.example.maidbooking.domain.push.Device;
import com.example.maidbooking.domain.push.DevicePlatform;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Two servers on one PostgreSQL database, as behind a load balancer: a lock taken on one holds on the other, a live
 * update or an ended session published on one reaches the apps connected to the other, a session opened on one
 * works on the other and after a restart, and a visit photo saved on one is read on the other.
 *
 * <p>Needs the local test database (see {@link PostgresStorageTest}); skipped when it isn't running.
 */
class TwoServersTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");

    private static ConfigurableApplicationContext first;
    private static ConfigurableApplicationContext second;

    @BeforeAll
    static void startTwoServers() {
        try (Connection ignored = DriverManager.getConnection(URL, "maid", "maid")) {
            // Reachable.
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
        first = server();
        second = server();
    }

    @AfterAll
    static void stop() {
        if (second != null) {
            second.close();
        }
        if (first != null) {
            first.close();
        }
    }

    private static ConfigurableApplicationContext server() {
        return new SpringApplicationBuilder(MaidBookingApplication.class)
                .profiles("dev", "postgres")
                // Arguments, which win over application.yml (builder defaults would not).
                .run("--server.port=0", "--spring.datasource.url=" + URL, "--spring.datasource.username=maid",
                        "--spring.datasource.password=maid", "--dispatch.sweep-seconds=0", "--demo-data.seed=false",
                        "--rate-limit.enabled=false");
    }

    @Test
    void aLockTakenOnOneServerHoldsOnTheOther() throws Exception {
        MaidLockManager one = first.getBean(MaidLockManager.class);
        MaidLockManager two = second.getBean(MaidLockManager.class);
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean secondInside = new AtomicBoolean();

        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> one.withLock("maid-x", () -> {
            held.countDown();
            await(release);
            // Nested locks on the same thread reuse its connection.
            return one.withLock("maid-x", () -> null);
        }));
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<Void> waiter = CompletableFuture.runAsync(() -> two.withLock("maid-x", () -> {
            secondInside.set(true);
            return null;
        }));
        Thread.sleep(500);
        assertThat(secondInside).isFalse();

        release.countDown();
        holder.get(10, TimeUnit.SECONDS);
        waiter.get(10, TimeUnit.SECONDS);
        assertThat(secondInside).isTrue();
        // Different keys never wait for each other.
        assertThat(two.withLock("maid-y", () -> "free")).isEqualTo("free");
    }

    @Test
    void anEventPublishedOnOneServerReachesAppsOnTheOther() throws Exception {
        LinkedBlockingQueue<LiveUpdates.Event> heard = new LinkedBlockingQueue<>();
        LiveUpdates.Subscription subscription = second.getBean(LiveUpdates.class)
                .subscribe(List.of(LiveUpdates.account("acc-two")), heard::add);
        try {
            first.getBean(LiveUpdates.class).publish(List.of(LiveUpdates.account("acc-two")),
                    new LiveUpdates.Event("booking", "b-1"));
            assertThat(heard.poll(10, TimeUnit.SECONDS)).isEqualTo(new LiveUpdates.Event("booking", "b-1"));
        } finally {
            subscription.close();
        }
    }

    @Test
    void signingOutOnOneServerClosesTheStreamOnTheOther() throws Exception {
        CountDownLatch ended = new CountDownLatch(1);
        second.getBean(LiveUpdates.class)
                .subscribe("session-two", List.of(LiveUpdates.account("acc-three")), event -> { }, ended::countDown);
        first.getBean(LiveUpdates.class).endSession("session-two");
        assertThat(ended.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(second.getBean(LiveUpdates.class).subscribers()).isZero();
    }

    @Test
    void aDeviceRegisteredOnOneServerIsKnownToTheOtherAndMovesWhenSignedInAgain() {
        DeviceRepository one = first.getBean(DeviceRepository.class);
        DeviceRepository two = second.getBean(DeviceRepository.class);
        Instant now = Instant.parse("2026-12-20T10:00:00Z");
        one.save(new Device("token-two-servers-1", DevicePlatform.ANDROID, "acc-a", "session-a", now));
        one.save(new Device("token-two-servers-1", DevicePlatform.ANDROID, "acc-b", "session-b", now.plusSeconds(1)));

        assertThat(two.findByToken("token-two-servers-1")).get()
                .satisfies(d -> assertThat(d.accountId()).isEqualTo("acc-b"));
        assertThat(two.findByAccount("acc-a")).isEmpty();
        two.delete("token-two-servers-1");
        assertThat(one.findByToken("token-two-servers-1")).isEmpty();
    }

    @Test
    void aVisitPhotoSavedOnOneServerIsReadOnTheOther() {
        PhotoStamp stamp = new PhotoStamp(Instant.now().truncatedTo(ChronoUnit.MILLIS), null, null, null, false, null, false, "Unknown device");
        String id = "ph-" + ThreadLocalRandom.current().nextInt(1_000_000);
        first.getBean(VisitPhotoStore.class).save(
                new VisitPhoto(id, "bk-two", "occ-two", "pro-two", PhotoKind.BEFORE, 2, 1, 1, stamp),
                new byte[] {7, 8});

        VisitPhotoStore two = second.getBean(VisitPhotoStore.class);
        assertThat(two.find(id)).hasValueSatisfying(p -> assertThat(p.stamp()).isEqualTo(stamp));
        assertThat(two.picture(id)).hasValueSatisfying(b -> assertThat(b).containsExactly(7, 8));
        two.delete(id);
        assertThat(first.getBean(VisitPhotoStore.class).find(id)).isEmpty();
    }

    @Test
    void aSessionOpenedOnOneServerWorksOnTheOtherUntilSignedOutThere() {
        String token = signIn(first, freshMobile());

        Principal onSecond = second.getBean(AuthService.class).authenticate(token, ClientInfo.UNKNOWN);
        assertThat(first.getBean(AuthService.class).authenticate(token, ClientInfo.UNKNOWN)).isEqualTo(onSecond);

        second.getBean(AuthService.class).signOut(onSecond);
        assertThatThrownBy(() -> first.getBean(AuthService.class).authenticate(token, ClientInfo.UNKNOWN))
                .isInstanceOfSatisfying(UnauthorizedException.class,
                        e -> assertThat(e.code()).isEqualTo("SESSION_ENDED"));
    }

    @Test
    void aSessionSurvivesARestartAndOnlyItsHashIsStored() throws SQLException {
        String token;
        Principal before;
        ConfigurableApplicationContext old = server();
        try {
            token = signIn(old, freshMobile());
            before = old.getBean(AuthService.class).authenticate(token, ClientInfo.UNKNOWN);
        } finally {
            old.close();
        }
        ConfigurableApplicationContext restarted = server();
        try {
            assertThat(restarted.getBean(AuthService.class).authenticate(token, ClientInfo.UNKNOWN)).isEqualTo(before);
        } finally {
            restarted.close();
        }

        String secret = first.getBean(TokenCodec.class).read(token, Instant.now()).orElseThrow().sessionSecret();
        assertThat(sessionRows("token_hash = ?", Session.idFor(secret))).isEqualTo(1);
        assertThat(sessionRows("token_hash = ?", secret)).isZero();
        // Nowhere in any column: neither the token nor the secret it carries.
        assertThat(sessionRows("row_to_json(s)::text like '%' || ? || '%'", secret)).isZero();
        assertThat(sessionRows("row_to_json(s)::text like '%' || ? || '%'", token)).isZero();
    }

    private static String signIn(ConfigurableApplicationContext server, String mobile) {
        AuthService auth = server.getBean(AuthService.class);
        // The dev profile's fixed sign-in code.
        return auth.verify(auth.requestCode(Role.CUSTOMER, mobile).challengeId(), "123456", ClientInfo.UNKNOWN, null).token();
    }

    /** A number no earlier run used, so the hourly limit on codes never trips. */
    private static String freshMobile() {
        return "9" + String.format("%09d", ThreadLocalRandom.current().nextInt(1_000_000_000));
    }

    private static int sessionRows(String where, String value) throws SQLException {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid");
             PreparedStatement query = connection.prepareStatement("select count(*) from sessions s where " + where)) {
            query.setString(1, value);
            try (ResultSet rows = query.executeQuery()) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
