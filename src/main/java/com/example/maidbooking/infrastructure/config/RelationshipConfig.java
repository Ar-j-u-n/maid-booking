package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.application.DeletionGuard;
import com.example.maidbooking.application.FavouriteService;
import com.example.maidbooking.application.GiftCardService;
import com.example.maidbooking.application.MoneyDeletionGuard;
import com.example.maidbooking.application.PassDeletionGuard;
import com.example.maidbooking.application.PromoService;
import com.example.maidbooking.application.RatingService;
import com.example.maidbooking.application.RelationshipPolicy;
import com.example.maidbooking.application.WalletLedger;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.FavouriteRepository;
import com.example.maidbooking.application.port.GiftCardRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.RatingRepository;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.PaymentMethodStrategy;
import com.example.maidbooking.infrastructure.persistence.InMemoryFavouriteRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryGiftCardRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryRatingRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcFavouriteRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcGiftCardRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcRatingRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Ratings, favourites and gift cards, and what has to be settled before a customer's account can be deleted
 * (Money and Pass visits left). Storage follows {@code storage.kind}, as in {@link StorageConfig}.
 */
@Configuration
@EnableConfigurationProperties(RelationshipConfig.Settings.class)
public class RelationshipConfig {

    /** {@code relationship.*} in application.yml; anything left out takes {@link RelationshipPolicy#standard()}. */
    @ConfigurationProperties("relationship")
    public record Settings(Integer ratingDays, List<String> ratingTags, Integer maxFavourites,
                           List<Integer> giftCardAmounts, Integer giftCardDays, Integer redeemAttempts,
                           Integer redeemWindowMinutes) {

        RelationshipPolicy policy() {
            RelationshipPolicy d = RelationshipPolicy.standard();
            return new RelationshipPolicy(
                    ratingDays == null ? d.ratingDays() : ratingDays,
                    ratingTags == null || ratingTags.isEmpty() ? d.ratingTags() : ratingTags,
                    maxFavourites == null ? d.maxFavourites() : maxFavourites,
                    giftCardAmounts == null || giftCardAmounts.isEmpty() ? d.giftCardAmounts() : giftCardAmounts,
                    giftCardDays == null ? d.giftCardDays() : giftCardDays,
                    redeemAttempts == null ? d.redeemAttempts() : redeemAttempts,
                    redeemWindowMinutes == null ? d.redeemWindowMinutes() : redeemWindowMinutes);
        }
    }

    /** The gift card purchases' own Idempotency-Keys. */
    public record GiftCardKeys(IdempotencyStore<String> store) {
    }

    @Bean
    RelationshipPolicy relationshipPolicy(Settings settings) {
        return settings.policy();
    }

    @Bean
    RatingService ratingService(BookingRepository bookings, MaidRepository maids, RatingRepository ratings,
                                CatalogueService catalogue, MaidLockManager locks, AuditTrail audit, Clock clock,
                                RelationshipPolicy policy) {
        return new RatingService(bookings, maids, ratings, catalogue, locks, audit, clock, policy);
    }

    @Bean
    FavouriteService favouriteService(FavouriteRepository favourites, BookingRepository bookings, MaidRepository maids,
                                      CatalogueService catalogue, Clock clock, RelationshipPolicy policy) {
        return new FavouriteService(favourites, bookings, maids, catalogue, clock, policy);
    }

    @Bean
    GiftCardService giftCardService(GiftCardRepository cards, WalletLedger ledger, AccountRepository accounts,
                                    List<PaymentMethodStrategy> methods,
                                    @Qualifier("externalGateway") PaymentGateway external, GiftCardKeys keys,
                                    AuditTrail audit, Clock clock, RelationshipPolicy policy) {
        return new GiftCardService(cards, ledger, accounts, new PaymentMethodStrategies(methods), external,
                keys.store(), audit, clock, policy);
    }

    @Bean
    DeletionGuard moneyDeletionGuard(WalletLedger ledger) {
        return new MoneyDeletionGuard(ledger);
    }

    @Bean
    DeletionGuard passDeletionGuard(PromoService promos,
                                    @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new PassDeletionGuard(promos, ZoneId.of(marketZone));
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        RatingRepository ratingRepository() {
            return new InMemoryRatingRepository();
        }

        @Bean
        FavouriteRepository favouriteRepository() {
            return new InMemoryFavouriteRepository();
        }

        @Bean
        GiftCardRepository giftCardRepository() {
            return new InMemoryGiftCardRepository();
        }

        @Bean
        GiftCardKeys giftCardKeys() {
            return new GiftCardKeys(new InMemoryIdempotencyStore<>());
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        RatingRepository ratingRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcRatingRepository(jdbc, json);
        }

        @Bean
        FavouriteRepository favouriteRepository(JdbcTemplate jdbc) {
            return new JdbcFavouriteRepository(jdbc);
        }

        @Bean
        GiftCardRepository giftCardRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcGiftCardRepository(jdbc, json);
        }

        @Bean
        GiftCardKeys giftCardKeys(JdbcTemplate jdbc, StorageJson json) {
            return new GiftCardKeys(new JdbcIdempotencyStore<>(jdbc, json, "gift-card", String.class));
        }
    }
}
