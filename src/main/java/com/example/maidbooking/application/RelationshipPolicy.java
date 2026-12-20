package com.example.maidbooking.application;

import java.time.Duration;
import java.util.List;

/**
 * The numbers behind ratings, favourites and gift cards (application.yml, {@code relationship.*}).
 *
 * @param ratingDays          a visit can be rated (by either side) for this many days after it is done
 * @param ratingTags          what a customer can say about a visit, besides stars
 * @param maxFavourites       how many professionals one customer can keep as favourites
 * @param giftCardAmounts     the gift card values on sale, in rupees
 * @param giftCardDays        how long a gift card can be used for
 * @param redeemAttempts      wrong gift card codes allowed per account in {@code redeemWindowMinutes}
 * @param redeemWindowMinutes see {@code redeemAttempts}
 */
public record RelationshipPolicy(int ratingDays, List<String> ratingTags, int maxFavourites,
                                 List<Integer> giftCardAmounts, int giftCardDays, int redeemAttempts,
                                 int redeemWindowMinutes) {

    public static RelationshipPolicy standard() {
        return new RelationshipPolicy(7,
                List.of("On time", "Thorough", "Friendly", "Followed instructions", "Left it tidy", "Came late",
                        "Missed some spots"),
                20, List.of(250, 500, 1000, 2000), 365, 5, 60);
    }

    public RelationshipPolicy {
        ratingTags = List.copyOf(ratingTags);
        giftCardAmounts = List.copyOf(giftCardAmounts);
        if (ratingDays < 1 || maxFavourites < 1 || giftCardAmounts.isEmpty() || giftCardDays < 1
                || redeemAttempts < 1 || redeemWindowMinutes < 1) {
            throw new IllegalArgumentException("relationship settings must be positive");
        }
    }

    public Duration ratingWindow() {
        return Duration.ofDays(ratingDays);
    }
}
