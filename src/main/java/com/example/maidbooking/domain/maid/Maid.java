package com.example.maidbooking.domain.maid;

import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A professional offering services in one city, working from one area ({@code locality}, free text) and taking
 * jobs anywhere in the city. Immutable. A record stored before cities existed has no city and is in
 * {@value Cities#DEFAULT_ID}.
 *
 * <p>{@code openToBoosts}: they may be asked for boosted visits outside their working hours (still within the
 * service's hours). A customer pays the boost when nobody is free otherwise; it all goes to whoever takes it.
 */
public record Maid(
        String id,
        String name,
        String locality,
        Set<Skill> skills,
        Pricing pricing,
        Gender gender,
        double rating,
        List<AvailabilityWindow> availability,
        ZoneId zone,
        MaidProfile profile,
        PartnerStatus status,
        String city,
        boolean openToBoosts) {

    public Maid {
        id = requireText(id, "id");
        name = requireText(name, "name");
        locality = requireText(locality, "locality");
        if (skills == null || skills.isEmpty()) {
            throw new ValidationException("A maid must offer at least one skill");
        }
        skills = Collections.unmodifiableSet(EnumSet.copyOf(skills));
        if (pricing == null) {
            throw new ValidationException("pricing is required");
        }
        if (gender == null) {
            throw new ValidationException("gender is required");
        }
        if (Double.isNaN(rating) || rating < 0 || rating > 5) {
            throw new ValidationException("Rating must be between 0 and 5");
        }
        if (availability == null || availability.isEmpty()) {
            throw new ValidationException("A maid needs at least one availability window");
        }
        availability = List.copyOf(availability);
        if (zone == null) {
            throw new ValidationException("time zone is required");
        }
        profile = profile == null ? MaidProfile.EMPTY : profile;
        status = status == null ? PartnerStatus.APPROVED : status;
        city = city == null || city.isBlank() ? Cities.DEFAULT_ID : Cities.require(city, "city").id();
    }

    /** Not open to boosts. */
    public Maid(String id, String name, String locality, Set<Skill> skills, Pricing pricing, Gender gender,
                double rating, List<AvailabilityWindow> availability, ZoneId zone, MaidProfile profile,
                PartnerStatus status, String city) {
        this(id, name, locality, skills, pricing, gender, rating, availability, zone, profile, status, city, false);
    }

    /** In {@value Cities#DEFAULT_ID}. */
    public Maid(String id, String name, String locality, Set<Skill> skills, Pricing pricing, Gender gender,
                double rating, List<AvailabilityWindow> availability, ZoneId zone, MaidProfile profile,
                PartnerStatus status) {
        this(id, name, locality, skills, pricing, gender, rating, availability, zone, profile, status, null);
    }

    public Maid(String id, String name, String locality, Set<Skill> skills, Pricing pricing, Gender gender,
                double rating, List<AvailabilityWindow> availability, ZoneId zone, MaidProfile profile) {
        this(id, name, locality, skills, pricing, gender, rating, availability, zone, profile, PartnerStatus.APPROVED);
    }

    /** A maid without a profile. */
    public Maid(String id, String name, String locality, Set<Skill> skills, Pricing pricing, Gender gender,
                double rating, List<AvailabilityWindow> availability, ZoneId zone) {
        this(id, name, locality, skills, pricing, gender, rating, availability, zone, MaidProfile.EMPTY);
    }

    public static Maid onboard(String name, String locality, Set<Skill> skills, Pricing pricing, Gender gender,
                               double rating, List<AvailabilityWindow> availability, ZoneId zone) {
        return onboard(name, locality, skills, pricing, gender, rating, availability, zone, MaidProfile.EMPTY);
    }

    public static Maid onboard(String name, String locality, Set<Skill> skills, Pricing pricing, Gender gender,
                               double rating, List<AvailabilityWindow> availability, ZoneId zone,
                               MaidProfile profile) {
        return new Maid(UUID.randomUUID().toString(), name, locality, skills, pricing, gender, rating, availability,
                zone, profile);
    }

    /**
     * The same professional with new working hours, services and prices; their profile, rating and existing
     * bookings are untouched.
     */
    public Maid withSchedule(List<AvailabilityWindow> newAvailability, Set<Skill> newSkills, Pricing newPricing) {
        return withSchedule(newAvailability, newSkills, newPricing, openToBoosts);
    }

    /** As above, and whether they may be asked for boosted visits outside those hours. */
    public Maid withSchedule(List<AvailabilityWindow> newAvailability, Set<Skill> newSkills, Pricing newPricing,
                             boolean boosts) {
        return new Maid(id, name, locality, newSkills, newPricing, gender, rating, newAvailability, zone, profile,
                status, city, boosts);
    }

    /** An admin's edit of who they are and where they work; services, prices, hours and status are untouched. */
    public Maid withDetails(String newName, String newLocality, MaidProfile newProfile) {
        return withDetails(newName, newLocality, city, newProfile);
    }

    /** As {@link #withDetails(String, String, MaidProfile)}, in another city as well. */
    public Maid withDetails(String newName, String newLocality, String newCity, MaidProfile newProfile) {
        if (status == PartnerStatus.DELETED) {
            throw new InvalidStateTransitionException("Professional " + id + " is deleted", "PARTNER_DELETED");
        }
        return new Maid(id, newName, newLocality, skills, pricing, gender, rating, availability, zone, newProfile,
                status, newCity, openToBoosts);
    }

    /** A review decision, suspension or reinstatement; see {@link PartnerStatus} for the moves allowed. */
    public Maid moveTo(PartnerStatus newStatus) {
        if (newStatus == status) {
            return this;
        }
        if (!status.canMoveTo(newStatus)) {
            throw new InvalidStateTransitionException("A professional who is " + status.name().toLowerCase()
                    + " can't become " + newStatus.name().toLowerCase(), "PARTNER_STATUS");
        }
        return withStatus(newStatus);
    }

    public Maid withStatus(PartnerStatus newStatus) {
        if (status == PartnerStatus.DELETED) {
            throw new InvalidStateTransitionException("Professional " + id + " is deleted", "PARTNER_DELETED");
        }
        if (newStatus == PartnerStatus.DELETED) {
            return retire();
        }
        return new Maid(id, name, locality, skills, pricing, gender, rating, availability, zone, profile, newStatus,
                city, openToBoosts);
    }

    /** Deletion: off search for good, with their name, bio and number removed. Past jobs keep the id. */
    public Maid retire() {
        return new Maid(id, "Former professional", locality, skills, pricing, gender, rating, availability, zone,
                new MaidProfile("", List.of(), profile.experienceYears(), profile.reviewCount(), null),
                PartnerStatus.DELETED, city);
    }

    /**
     * The same professional with one more customer rating: the average moves to include {@code stars} and the
     * count goes up by one. The seeded rating and count are the starting point.
     */
    public Maid withNewRating(int stars) {
        int count = profile.reviewCount();
        double average = BigDecimal.valueOf(rating * count + stars)
                .divide(BigDecimal.valueOf(count + 1L), 2, java.math.RoundingMode.HALF_UP).doubleValue();
        return new Maid(id, name, locality, skills, pricing, gender, average, availability, zone,
                new MaidProfile(profile.bio(), profile.languages(), profile.experienceYears(), count + 1,
                        profile.mobile()),
                status, city, openToBoosts);
    }

    /** Customers see and book only approved professionals. */
    public boolean isListed() {
        return status == PartnerStatus.APPROVED;
    }

    /** True when their profile has this (already normalised) mobile number. */
    public boolean hasMobile(String mobile) {
        return mobile != null && mobile.equals(profile.mobile());
    }

    public boolean offers(Skill skill) {
        return skills.contains(skill);
    }

    public boolean servesLocality(String requested) {
        return requested != null && locality.equalsIgnoreCase(requested.trim());
    }

    /** {@code cityId} is a catalogue id. */
    public boolean isIn(String cityId) {
        return city.equals(cityId);
    }

    public boolean isWithinAvailability(TimeSlot slot) {
        return availability.stream().anyMatch(window -> window.covers(slot, zone));
    }

    /** Free = inside a working window AND not overlapping any slot they are already booked for. */
    public boolean isAvailableFor(TimeSlot slot, Collection<TimeSlot> busySlots) {
        return isAvailableFor(slot, busySlots, false);
    }

    /**
     * Whether they work then: inside their hours, or, for a {@code boosted} visit, outside them too if they are
     * open to boosts. Service hours are the caller's to check (a cart slot always lies within them).
     */
    public boolean worksAt(TimeSlot slot, boolean boosted) {
        return isWithinAvailability(slot) || (boosted && openToBoosts);
    }

    /** As {@link #isAvailableFor(TimeSlot, Collection)}, for a visit that may be {@code boosted}. */
    public boolean isAvailableFor(TimeSlot slot, Collection<TimeSlot> busySlots, boolean boosted) {
        return worksAt(slot, boosted) && busySlots.stream().noneMatch(slot::overlaps);
    }

    public BigDecimal quote(TimeSlot slot) {
        return pricing.priceFor(slot);
    }

    public BigDecimal quote(Skill service, TimeSlot slot) {
        return pricing.priceFor(service, slot);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ValidationException(field + " is required");
        }
        return value.trim();
    }
}
