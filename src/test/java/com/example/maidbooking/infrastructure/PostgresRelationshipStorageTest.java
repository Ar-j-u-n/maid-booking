package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.application.port.FavouriteRepository;
import com.example.maidbooking.application.port.GiftCardRepository;
import com.example.maidbooking.application.port.RatingRepository;
import com.example.maidbooking.domain.relationship.Favourite;
import com.example.maidbooking.domain.relationship.GiftCard;
import com.example.maidbooking.domain.relationship.HouseholdRating;
import com.example.maidbooking.domain.relationship.VisitRating;
import com.example.maidbooking.support.Fixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * Ratings, favourites and gift cards on PostgreSQL (migration V10): one rating of each kind per visit, a favourite
 * kept once, and a gift card that can be marked used only once. Skipped without the local test database.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:postgresql://localhost:5432/maidbooking_test}",
        "spring.datasource.username=maid",
        "spring.datasource.password=maid",
        "demo-data.seed=false"})
@ActiveProfiles({"dev", "postgres"})
@DirtiesContext
class PostgresRelationshipStorageTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");

    @BeforeAll
    static void emptyDatabase() {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid")) {
            connection.createStatement().execute("drop schema public cascade; create schema public");
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
    }

    @Autowired
    RatingRepository ratings;

    @Autowired
    FavouriteRepository favourites;

    @Autowired
    GiftCardRepository cards;

    private static final Instant NOW = Fixtures.NOW;

    @Test
    void ratingsAreOnePerVisitAndListNewestFirst() {
        VisitRating first = new VisitRating("occ-1", "b-1", "cust-1", "pro-1", 5, List.of("On time"), "Great", NOW);
        assertThat(ratings.addVisitRating(first)).isTrue();
        assertThat(ratings.addVisitRating(new VisitRating("occ-1", "b-1", "cust-1", "pro-1", 1, List.of(), null,
                NOW.plusSeconds(5)))).isFalse();
        ratings.addVisitRating(new VisitRating("occ-2", "b-2", "cust-1", "pro-1", 4, List.of(), null,
                NOW.plusSeconds(60)));
        assertThat(ratings.visitRating("occ-1")).contains(first);
        assertThat(ratings.visitRatingsByCustomer("cust-1")).extracting(VisitRating::occurrenceId)
                .containsExactly("occ-2", "occ-1");

        HouseholdRating household = new HouseholdRating("occ-1", "b-1", "pro-1", "cust-1", 4, "Kind", NOW);
        assertThat(ratings.addHouseholdRating(household)).isTrue();
        assertThat(ratings.addHouseholdRating(household)).isFalse();
        assertThat(ratings.householdRatingsOf("cust-1")).containsExactly(household);
        assertThat(ratings.householdRatingsByMaid("pro-1")).containsExactly(household);
    }

    @Test
    void favouritesAreKeptOnce() {
        favourites.add(new Favourite("cust-9", "pro-1", NOW));
        favourites.add(new Favourite("cust-9", "pro-1", NOW.plusSeconds(1)));
        favourites.add(new Favourite("cust-9", "pro-2", NOW.plusSeconds(2)));
        assertThat(favourites.findByCustomer("cust-9")).extracting(Favourite::maidId).containsExactly("pro-2", "pro-1");
        favourites.remove("cust-9", "pro-2");
        assertThat(favourites.findByCustomer("cust-9")).extracting(Favourite::maidId).containsExactly("pro-1");
    }

    @Test
    void aGiftCardIsFoundByItsHashAndUsedOnce() {
        GiftCard card = cards.save(new GiftCard("gc-1", "ABCD-EFGH-JKLM", "hash-1", "cust-1",
                new BigDecimal("500.00"), NOW, NOW.plus(Duration.ofDays(365)), "UPI", "ref-1", null, null));
        assertThat(cards.findByCodeHash("hash-1")).contains(card);
        assertThat(cards.markRedeemed("gc-1", "cust-2", NOW.plusSeconds(10))).isTrue();
        assertThat(cards.markRedeemed("gc-1", "cust-3", NOW.plusSeconds(20))).isFalse();
        GiftCard used = cards.findByBuyer("cust-1").get(0);
        assertThat(used.redeemedBy()).isEqualTo("cust-2");
        assertThat(cards.findAll()).hasSize(1);
    }
}
