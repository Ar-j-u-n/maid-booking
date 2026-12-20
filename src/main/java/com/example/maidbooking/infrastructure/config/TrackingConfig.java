package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.BookingChanges;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.LocationTidier;
import com.example.maidbooking.application.VisitTracking;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.VisitLocationStore;
import com.example.maidbooking.infrastructure.dispatch.TrackingSweeper;
import com.example.maidbooking.infrastructure.persistence.InMemoryVisitLocationStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcVisitLocationStore;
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
 * Following a professional to the door: their latest point while on the way, the customer's map and Home bar.
 * Rules from {@code tracking.*}; storage follows {@code storage.kind} like {@link StorageConfig}.
 */
@Configuration
@EnableConfigurationProperties(TrackingProperties.class)
public class TrackingConfig {

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        VisitLocationStore visitLocationStore() {
            return new InMemoryVisitLocationStore();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        VisitLocationStore visitLocationStore(JdbcTemplate jdbc) {
            return new JdbcVisitLocationStore(jdbc);
        }
    }

    @Bean
    public VisitTracking visitTracking(BookingRepository bookings, MaidRepository maids, VisitLocationStore store,
                                       BookingChanges changes, MaidLockManager locks, TrackingProperties properties,
                                       Clock clock, @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new VisitTracking(bookings, maids, store, changes.progress(), locks, properties.rules(), clock,
                ZoneId.of(marketZone));
    }

    /** Forgets a point as soon as its visit moves on (every booking event). */
    @Bean(destroyMethod = "close")
    LocationTidier locationTidier(LiveUpdates live, VisitTracking tracking) {
        LocationTidier tidier = new LocationTidier(tracking);
        live.addSink(tidier);
        return tidier;
    }

    /** Forgets stale points; {@code tracking.sweep-seconds: 0} stops it. */
    @Bean
    @ConditionalOnExpression("${tracking.sweep-seconds:30} > 0")
    public TrackingSweeper trackingSweeper(VisitTracking tracking, TrackingProperties properties) {
        return new TrackingSweeper(tracking, properties.sweepEverySeconds());
    }
}
