package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.photo.PhotoStamp;
import com.example.maidbooking.domain.photo.VisitPhoto;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcVisitPhotoStore;
import com.example.maidbooking.support.Fixtures;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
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
 * Visit photos on PostgreSQL (V16): the stamp facts come back as saved, a visit's photos list oldest first, the
 * picture is read on its own, and old photos are swept. Skipped when the test database isn't running.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:postgresql://localhost:5432/maidbooking_test}",
        "spring.datasource.username=maid",
        "spring.datasource.password=maid"})
@ActiveProfiles({"dev", "postgres"})
class PostgresVisitPhotoStoreTest {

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
    VisitPhotoStore store;

    @Test
    void keepsEachPhotoWithItsStampUntilDeletedOrSwept() {
        assertThat(store).isInstanceOf(JdbcVisitPhotoStore.class);
        PhotoStamp located = new PhotoStamp(T, 12.9719, 77.6412, 12.0, true, 4500, true, "Test Maker Model 1");
        PhotoStamp unlocated = new PhotoStamp(T.plus(Duration.ofDays(2)), null, null, null, false, null, false,
                "Unknown device");
        store.save(new VisitPhoto("ph-2", "bk-1", "occ-1", "pro-asha", PhotoKind.AFTER, 3, 30, 20, unlocated),
                new byte[] {4, 5, 6});
        store.save(new VisitPhoto("ph-1", "bk-1", "occ-1", "pro-asha", PhotoKind.BEFORE, 3, 40, 30, located),
                new byte[] {1, 2, 3});

        assertThat(store.find("ph-1")).hasValueSatisfying(p -> {
            assertThat(p.kind()).isEqualTo(PhotoKind.BEFORE);
            assertThat(p.width()).isEqualTo(40);
            assertThat(p.stamp()).isEqualTo(located);
        });
        assertThat(store.find("ph-2")).hasValueSatisfying(p -> assertThat(p.stamp()).isEqualTo(unlocated));
        assertThat(store.ofOccurrence("occ-1")).extracting(VisitPhoto::id).containsExactly("ph-1", "ph-2");
        assertThat(store.picture("ph-1")).hasValueSatisfying(b -> assertThat(b).containsExactly(1, 2, 3));

        assertThat(store.deleteTakenBefore(T.plusSeconds(1))).isEqualTo(1);
        assertThat(store.find("ph-1")).isEmpty();
        store.delete("ph-2");
        assertThat(store.ofOccurrence("occ-1")).isEmpty();
        assertThat(store.picture("ph-2")).isEmpty();
        store.delete("missing");
    }
}
