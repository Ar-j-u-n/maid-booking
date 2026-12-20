package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.LocationIntegrity;
import com.example.maidbooking.application.PhotoLinks;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.infrastructure.dispatch.VisitPhotoSweeper;
import com.example.maidbooking.infrastructure.persistence.InMemoryVisitPhotoStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcVisitPhotoStore;
import com.example.maidbooking.infrastructure.photos.Java2dPhotoProcessor;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Visit photos and honest locations: the rules from {@code visit-photos.*} and {@code visit-integrity.*}, the store
 * (following {@code storage.kind} like {@link StorageConfig}), the links' key (from the session token secret) and the
 * sweep that deletes old photos.
 */
@Configuration
@EnableConfigurationProperties({VisitPhotosProperties.class, VisitIntegrityProperties.class})
public class VisitPhotosConfig {

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        VisitPhotoStore visitPhotoStore() {
            return new InMemoryVisitPhotoStore();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        VisitPhotoStore visitPhotoStore(JdbcTemplate jdbc) {
            return new JdbcVisitPhotoStore(jdbc);
        }
    }

    @Bean
    public LocationIntegrity locationIntegrity(VisitIntegrityProperties properties, AuditTrail audit) {
        return new LocationIntegrity(properties.rules(), audit);
    }

    @Bean
    public VisitPhotoService visitPhotoService(BookingRepository bookings, MaidRepository maids,
                                               BookingChangeStore progress, VisitPhotoStore store,
                                               LocationIntegrity integrity, MaidLockManager locks, AuditTrail audit,
                                               VisitPhotosProperties properties, Clock clock,
                                               @Value("${auth.token-secret:}") String tokenSecret,
                                               @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        var rules = properties.rules();
        return new VisitPhotoService(bookings, maids, progress, store, new Java2dPhotoProcessor(),
                new PhotoLinks(tokenSecret, rules.linkLifetime(), clock), integrity, locks, audit, rules, clock,
                ZoneId.of(marketZone));
    }

    /** Deletes photos past {@code visit-photos.keep-days}; {@code visit-photos.sweep-minutes: 0} stops it. */
    @Bean
    @ConditionalOnExpression("${visit-photos.sweep-minutes:60} > 0")
    public VisitPhotoSweeper visitPhotoSweeper(VisitPhotoService photos, VisitPhotosProperties properties) {
        return new VisitPhotoSweeper(photos, properties.sweepEveryMinutes());
    }
}
