package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.port.VisitLocationStore;
import com.example.maidbooking.domain.change.VisitLocation;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcVisitLocationStore;
import com.example.maidbooking.support.Fixtures;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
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
 * Professionals' latest points on PostgreSQL (V13): one per visit, replaced as they move, found by booking, deleted.
 * Skipped when the test database isn't running.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:postgresql://localhost:5432/maidbooking_test}",
        "spring.datasource.username=maid",
        "spring.datasource.password=maid"})
@ActiveProfiles({"dev", "postgres"})
class PostgresVisitLocationStoreTest {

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
    VisitLocationStore store;

    @Test
    void keepsOnlyTheLatestPointOfEachVisit() {
        assertThat(store).isInstanceOf(JdbcVisitLocationStore.class);

        store.save(new VisitLocation("occ-1", "bk-1", "pro-asha", 12.9352, 77.6245, 25.0, T));
        store.save(new VisitLocation("occ-1", "bk-1", "pro-asha", 12.9400, 77.6300, null, T.plusSeconds(10)));
        store.save(new VisitLocation("occ-2", "bk-2", "pro-lakshmi", 13.0, 77.5, 8.5, T));

        assertThat(store.find("occ-1")).hasValueSatisfying(p -> {
            assertThat(p.lat()).isEqualTo(12.94);
            assertThat(p.lng()).isEqualTo(77.63);
            assertThat(p.accuracyMeters()).isNull();
            assertThat(p.recordedAt()).isEqualTo(T.plusSeconds(10));
        });
        assertThat(store.find("occ-2")).hasValueSatisfying(p -> assertThat(p.accuracyMeters()).isEqualTo(8.5));
        assertThat(store.ofBooking("bk-1")).extracting(VisitLocation::occurrenceId).containsExactly("occ-1");
        assertThat(store.all()).hasSize(2);

        store.delete("occ-1");
        assertThat(store.find("occ-1")).isEmpty();
        assertThat(store.all()).extracting(VisitLocation::occurrenceId).containsExactly("occ-2");
        store.delete("missing");
    }
}
