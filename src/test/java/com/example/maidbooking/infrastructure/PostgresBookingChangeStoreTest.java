package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.change.Reschedule;
import com.example.maidbooking.domain.change.VisitProgress;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcBookingChangeStore;
import com.example.maidbooking.support.Fixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;

/**
 * Changes to bookings on PostgreSQL (V9): progress, requests for more time, moves and the customer's choices are
 * written, updated and read back, and the open ones are found. Skipped when the test database isn't running.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:postgresql://localhost:5432/maidbooking_test}",
        "spring.datasource.username=maid",
        "spring.datasource.password=maid"})
@ActiveProfiles({"dev", "postgres"})
class PostgresBookingChangeStoreTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");
    private static final Instant T = Fixtures.NOW;

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Fixtures.NOW, ZoneOffset.UTC);
        }
    }

    @BeforeAll
    static void emptyDatabase() {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid")) {
            connection.createStatement().execute("drop schema public cascade; create schema public");
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
    }

    @Autowired
    BookingChangeStore store;

    @Test
    void writesUpdatesAndReadsBackEveryKindOfChange() {
        assertThat(store).isInstanceOf(JdbcBookingChangeStore.class);

        VisitProgress progress = new VisitProgress("occ-1", "bk-1", "pro-asha", null, null).onTheWay(T);
        store.save(progress);
        store.save(progress.arrived(T.plusSeconds(600)));
        assertThat(store.progress("occ-1")).hasValueSatisfying(p -> {
            assertThat(p.step()).isEqualTo(VisitProgress.Step.ARRIVED);
            assertThat(p.onTheWayAt()).isEqualTo(T);
        });
        assertThat(store.progressOf("bk-1")).hasSize(1);

        Extension asked = new Extension("ext-1", "bk-1", "occ-1", "pro-asha", 30, new BigDecimal("103.95"), "pay-9",
                Extension.Status.PENDING, T, null);
        store.save(asked);
        assertThat(store.pendingExtensions()).extracting(Extension::id).containsExactly("ext-1");
        store.save(asked.answer(Extension.Status.ACCEPTED, T.plusSeconds(60)));
        assertThat(store.pendingExtensions()).isEmpty();
        assertThat(store.extension("ext-1")).hasValueSatisfying(e -> {
            assertThat(e.status()).isEqualTo(Extension.Status.ACCEPTED);
            assertThat(e.amount()).isEqualByComparingTo("103.95");
        });
        assertThat(store.extensionsOf("bk-1")).hasSize(1);

        store.save(new Reschedule("rs-1", "bk-1", "occ-1", T, T.plus(Duration.ofHours(4)), "pro-asha", "pro-asha",
                BigDecimal.ZERO, T));
        assertThat(store.reschedulesOf("bk-1")).extracting(Reschedule::to).containsExactly(T.plus(Duration.ofHours(4)));

        Recovery held = new Recovery("rc-1", "bk-2", "cust-1", Recovery.Cause.COMPANY_CANCELLED, List.of("occ-2"),
                new BigDecimal("300.00"), T, null, null, null, null);
        store.save(held);
        assertThat(store.openRecoveries()).extracting(Recovery::id).containsExactly("rc-1");
        store.save(held.settle(Recovery.Choice.CREDITS, T.plusSeconds(60), null, new BigDecimal("30")));
        assertThat(store.openRecoveries()).isEmpty();
        assertThat(store.recoveriesOf("bk-2")).singleElement().satisfies(r -> {
            assertThat(r.choice()).isEqualTo(Recovery.Choice.CREDITS);
            assertThat(r.occurrenceIds()).containsExactly("occ-2");
            assertThat(r.bonus()).isEqualByComparingTo("30");
        });
        assertThat(store.recovery("missing")).isEmpty();
    }
}
