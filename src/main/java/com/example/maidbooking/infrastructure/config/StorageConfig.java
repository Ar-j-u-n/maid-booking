package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.CancellationResult;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.application.port.WaitlistRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAddressRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryWaitlistRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcAddressRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcWaitlistRepository;
import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.application.LiveBookingRepository;
import com.example.maidbooking.application.LiveSessionRepository;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.OtpRepository;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.application.port.LedgerRepository;
import com.example.maidbooking.application.port.ReferralRepository;
import com.example.maidbooking.application.port.CatalogueRepository;
import com.example.maidbooking.application.port.CouponRepository;
import com.example.maidbooking.application.port.PassRepository;
import com.example.maidbooking.application.port.RuleSetRepository;
import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.infrastructure.persistence.InMemoryBookingRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryMaidRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryOtpRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryPaymentRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryLedgerRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryReferralRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryCatalogueRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryCouponRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryPassRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryRuleSetRepository;
import com.example.maidbooking.infrastructure.persistence.InMemorySessionRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcAccountRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcAuditLog;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcBookingRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcMaidRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcOtpRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcPaymentRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcLedgerRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcReferralRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcCatalogueRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcCouponRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcPassRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcRuleSetRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcSessionRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Where data lives, set by {@code storage.kind}:
 * <ul>
 *   <li>{@code memory} (default): in the process, gone on restart. Tests and quick demos.</li>
 *   <li>{@code postgres}: PostgreSQL, schema managed by Flyway ({@code db/migration}). Run with
 *       {@code --spring.profiles.active=postgres}, which sets this and the connection.</li>
 * </ul>
 */
public final class StorageConfig {

    private StorageConfig() {
    }

    /** The three idempotency-key stores: each kind of request keeps its own keys. */
    public record IdempotencyStores(IdempotencyStore<String> bookings,
                                    IdempotencyStore<String> payments,
                                    IdempotencyStore<CancellationResult> cancellations,
                                    IdempotencyStore<String> topUps,
                                    IdempotencyStore<String> passes) {
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        MaidRepository maidRepository() {
            return new InMemoryMaidRepository();
        }

        @Bean
        BookingRepository bookingRepository(LiveUpdates live) {
            return new LiveBookingRepository(new InMemoryBookingRepository(), live);
        }

        @Bean
        PaymentRepository paymentRepository() {
            return new InMemoryPaymentRepository();
        }

        @Bean
        IdempotencyStores idempotencyStores() {
            return new IdempotencyStores(new InMemoryIdempotencyStore<>(), new InMemoryIdempotencyStore<>(),
                    new InMemoryIdempotencyStore<>(), new InMemoryIdempotencyStore<>(),
                    new InMemoryIdempotencyStore<>());
        }

        @Bean
        AccountRepository accountRepository() {
            return new InMemoryAccountRepository();
        }

        @Bean
        OtpRepository otpRepository() {
            return new InMemoryOtpRepository();
        }

        @Bean
        SessionRepository sessionRepository(LiveUpdates live) {
            return new LiveSessionRepository(new InMemorySessionRepository(), live);
        }

        @Bean
        AuditLog auditLog() {
            return new InMemoryAuditLog();
        }

        @Bean
        CouponRepository couponRepository() {
            return new InMemoryCouponRepository();
        }

        @Bean
        PassRepository passRepository() {
            return new InMemoryPassRepository();
        }

        @Bean
        RuleSetRepository ruleSetRepository() {
            return new InMemoryRuleSetRepository();
        }

        @Bean
        CatalogueRepository catalogueRepository() {
            return new InMemoryCatalogueRepository();
        }

        @Bean
        LedgerRepository ledgerRepository() {
            return new InMemoryLedgerRepository();
        }

        @Bean
        ReferralRepository referralRepository() {
            return new InMemoryReferralRepository();
        }

        @Bean
        AddressRepository addressRepository() {
            return new InMemoryAddressRepository();
        }

        @Bean
        WaitlistRepository waitlistRepository() {
            return new InMemoryWaitlistRepository();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        StorageJson storageJson() {
            return new StorageJson();
        }

        @Bean
        MaidRepository maidRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcMaidRepository(jdbc, json);
        }

        @Bean
        BookingRepository bookingRepository(JdbcTemplate jdbc, StorageJson json, LiveUpdates live) {
            return new LiveBookingRepository(new JdbcBookingRepository(jdbc, json), live);
        }

        @Bean
        PaymentRepository paymentRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcPaymentRepository(jdbc, json);
        }

        @Bean
        IdempotencyStores idempotencyStores(JdbcTemplate jdbc, StorageJson json) {
            return new IdempotencyStores(
                    new JdbcIdempotencyStore<>(jdbc, json, "booking", String.class),
                    new JdbcIdempotencyStore<>(jdbc, json, "payment", String.class),
                    new JdbcIdempotencyStore<>(jdbc, json, "cancellation", CancellationResult.class),
                    new JdbcIdempotencyStore<>(jdbc, json, "top-up", String.class),
                    new JdbcIdempotencyStore<>(jdbc, json, "pass", String.class));
        }

        @Bean
        CouponRepository couponRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcCouponRepository(jdbc, json);
        }

        @Bean
        PassRepository passRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcPassRepository(jdbc, json);
        }

        @Bean
        RuleSetRepository ruleSetRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcRuleSetRepository(jdbc, json);
        }

        @Bean
        CatalogueRepository catalogueRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcCatalogueRepository(jdbc, json);
        }

        @Bean
        LedgerRepository ledgerRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcLedgerRepository(jdbc, json);
        }

        @Bean
        ReferralRepository referralRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcReferralRepository(jdbc, json);
        }

        @Bean
        AddressRepository addressRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcAddressRepository(jdbc, json);
        }

        @Bean
        WaitlistRepository waitlistRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcWaitlistRepository(jdbc, json);
        }

        @Bean
        AccountRepository accountRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcAccountRepository(jdbc, json);
        }

        @Bean
        OtpRepository otpRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcOtpRepository(jdbc, json);
        }

        @Bean
        SessionRepository sessionRepository(JdbcTemplate jdbc, LiveUpdates live) {
            return new LiveSessionRepository(new JdbcSessionRepository(jdbc), live);
        }

        @Bean
        AuditLog auditLog(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcAuditLog(jdbc, json);
        }
    }
}
