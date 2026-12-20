package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.AvailabilityService;
import com.example.maidbooking.application.BookingChanges;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.Dispatcher;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.PaymentService;
import com.example.maidbooking.application.RuleBook;
import com.example.maidbooking.application.WalletLedger;
import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.PaymentMethodStrategy;
import com.example.maidbooking.infrastructure.dispatch.BookingChangesSweeper;
import com.example.maidbooking.infrastructure.persistence.InMemoryBookingChangeStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcBookingChangeStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Changing a booking after it is made: moving a visit, "on my way" and "arrived", more time during a visit, and the
 * customer's choice after a visit we couldn't serve. Rules from {@code booking-changes.*}; storage follows
 * {@code storage.kind} like {@link StorageConfig}.
 */
@Configuration
@EnableConfigurationProperties(BookingChangesProperties.class)
public class BookingChangesConfig {

    /** Idempotency keys of moves and of requests for more time, each kind on its own. */
    public record BookingChangeKeys(IdempotencyStore<String> reschedules, IdempotencyStore<String> extensions) {
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        BookingChangeStore bookingChangeStore() {
            return new InMemoryBookingChangeStore();
        }

        @Bean
        BookingChangeKeys bookingChangeKeys() {
            return new BookingChangeKeys(new InMemoryIdempotencyStore<>(), new InMemoryIdempotencyStore<>());
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        BookingChangeStore bookingChangeStore(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcBookingChangeStore(jdbc, json);
        }

        @Bean
        BookingChangeKeys bookingChangeKeys(JdbcTemplate jdbc, StorageJson json) {
            return new BookingChangeKeys(new JdbcIdempotencyStore<>(jdbc, json, "reschedule", String.class),
                    new JdbcIdempotencyStore<>(jdbc, json, "extension", String.class));
        }
    }

    @Bean
    public BookingChanges bookingChanges(BookingRepository bookings, MaidRepository maids, PaymentRepository payments,
                                         PaymentGateway gateway, List<PaymentMethodStrategy> methods,
                                         WalletLedger ledger, AvailabilityService availability, Dispatcher dispatcher,
                                         BookingService bookingService, PaymentService paymentService,
                                         RuleBook rules, MaidLockManager locks, BookingChangeStore store,
                                         BookingChangeKeys keys, AuditTrail audit, LiveUpdates live,
                                         BookingChangesProperties properties, Clock clock,
                                         @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new BookingChanges(new BookingChanges.Parts(bookings, maids, payments, gateway,
                new PaymentMethodStrategies(methods), ledger, availability, dispatcher, bookingService,
                paymentService, rules, locks, store, keys.reschedules(), keys.extensions(), audit,
                properties.rules(),
                booking -> live.publish(List.of(LiveUpdates.account(booking.customerId()),
                        LiveUpdates.maid(booking.maidId())), new LiveUpdates.Event("booking", booking.id())),
                clock, ZoneId.of(marketZone)));
    }

    /** Settles stale requests for more time and unchosen recoveries; {@code booking-changes.sweep-seconds: 0} stops it. */
    @Bean
    @ConditionalOnExpression("${booking-changes.sweep-seconds:60} > 0")
    public BookingChangesSweeper bookingChangesSweeper(BookingChanges changes, BookingChangesProperties properties) {
        return new BookingChangesSweeper(changes, properties.sweepEverySeconds());
    }
}
