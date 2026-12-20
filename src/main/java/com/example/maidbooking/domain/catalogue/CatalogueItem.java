package com.example.maidbooking.domain.catalogue;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * One task a customer can add to the cart ("Sweeping & Mopping"), with the lengths it can be booked for and the
 * base price of each. A professional needs {@code skill} to do it. Read from the catalogue content, never
 * hard-coded.
 *
 * @param image       server-relative path, e.g. {@code /media/task_mopping.jpg}
 * @param badge       a short tag such as "New", or null
 * @param rating      the average rating shown on the card, 0 to 5
 * @param ratingCount how many ratings it is from
 * @param pairsWith   ids of services often added with it, in order
 * @param hidden      no longer sold: left out of what customers see, but still names the bookings made with it
 */
public record CatalogueItem(
        String id,
        String name,
        String category,
        Skill skill,
        String image,
        String badge,
        double rating,
        int ratingCount,
        List<DurationPrice> durations,
        int defaultMinutes,
        String summary,
        List<String> included,
        List<String> excluded,
        List<Step> steps,
        List<Faq> faqs,
        List<String> pairsWith,
        boolean hidden) {

    /** A bookable length and its base price and MRP (the struck-out price), in rupees, GST not included. */
    public record DurationPrice(int minutes, BigDecimal price, BigDecimal mrp) {

        public DurationPrice {
            if (minutes < 15 || minutes > 480 || minutes % 15 != 0) {
                throw new ValidationException("Durations are 15 to 480 minutes, in steps of 15: " + minutes);
            }
            if (price == null || price.signum() <= 0) {
                throw new ValidationException("A price must be positive");
            }
            mrp = mrp == null || mrp.compareTo(price) < 0 ? price : mrp;
        }
    }

    /** One step of "How it works". */
    public record Step(String title, String body) {
    }

    public record Faq(String question, String answer) {
    }

    public CatalogueItem {
        if (id == null || id.isBlank() || name == null || name.isBlank()) {
            throw new ValidationException("A catalogue service needs an id and a name");
        }
        if (skill == null) {
            throw new ValidationException("Service " + id + " needs a skill");
        }
        if (durations == null || durations.isEmpty()) {
            throw new ValidationException("Service " + id + " needs at least one duration");
        }
        durations = durations.stream().sorted(Comparator.comparingInt(DurationPrice::minutes)).toList();
        for (int i = 1; i < durations.size(); i++) {
            if (durations.get(i).minutes() == durations.get(i - 1).minutes()) {
                throw new ValidationException("Service " + id + " lists " + durations.get(i).minutes()
                        + " minutes twice");
            }
        }
        if (defaultMinutes == 0) {
            defaultMinutes = durations.get(0).minutes();
        }
        final int chosen = defaultMinutes;
        if (durations.stream().noneMatch(d -> d.minutes() == chosen)) {
            throw new ValidationException("Service " + id + ": the default length must be one of its durations");
        }
        if (Double.isNaN(rating) || rating < 0 || rating > 5 || ratingCount < 0) {
            throw new ValidationException("Service " + id + ": rating 0 to 5, count 0 or more");
        }
        badge = badge == null || badge.isBlank() ? null : badge.trim();
        summary = summary == null ? "" : summary.trim();
        included = included == null ? List.of() : List.copyOf(included);
        excluded = excluded == null ? List.of() : List.copyOf(excluded);
        steps = steps == null ? List.of() : List.copyOf(steps);
        faqs = faqs == null ? List.of() : List.copyOf(faqs);
        pairsWith = pairsWith == null ? List.of() : List.copyOf(pairsWith);
    }

    /** A service on sale. */
    public CatalogueItem(String id, String name, String category, Skill skill, String image, String badge, double rating,
                         int ratingCount, List<DurationPrice> durations, int defaultMinutes, String summary,
                         List<String> included, List<String> excluded, List<Step> steps, List<Faq> faqs,
                         List<String> pairsWith) {
        this(id, name, category, skill, image, badge, rating, ratingCount, durations, defaultMinutes, summary, included,
                excluded, steps, faqs, pairsWith, false);
    }

    /** The same service, pairing only with services in {@code kept}. */
    CatalogueItem pairingOnlyWith(Set<String> kept) {
        return new CatalogueItem(id, name, category, skill, image, badge, rating, ratingCount, durations, defaultMinutes,
                summary, included, excluded, steps, faqs, pairsWith.stream().filter(kept::contains).toList(), hidden);
    }

    public Optional<DurationPrice> duration(int minutes) {
        return durations.stream().filter(d -> d.minutes() == minutes).findFirst();
    }

    public boolean allows(int minutes) {
        return duration(minutes).isPresent();
    }

    /** The next longer length after {@code minutes}, if any. */
    public Optional<DurationPrice> longerThan(int minutes) {
        return durations.stream().filter(d -> d.minutes() > minutes).findFirst();
    }

    public List<Integer> minutesAllowed() {
        return durations.stream().map(DurationPrice::minutes).toList();
    }
}
