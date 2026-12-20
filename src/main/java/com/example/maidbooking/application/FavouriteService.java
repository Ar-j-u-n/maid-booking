package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.FavouriteRepository;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.relationship.Favourite;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A customer's favourite professionals: marked from a past booking with them, listed on home with what they did
 * last time so the customer can book them again (the cart then asks for them first).
 */
public final class FavouriteService {

    /** A cart line to book again: a service and its length. */
    public record Item(String serviceId, int minutes) {
    }

    /**
     * A favourite as home shows it. {@code bookable}: still taking visits (approved); {@code lastItems}: what the
     * customer booked with them last time, in {@code city}.
     */
    public record FavouriteView(String maidId, String name, double rating, int ratingCount, String ratingLabel,
                                String city, boolean bookable, Instant lastVisit, String lastBookingId,
                                List<Item> lastItems) {
    }

    private final FavouriteRepository favourites;
    private final BookingRepository bookings;
    private final MaidRepository maids;
    private final CatalogueService catalogue;
    private final Clock clock;
    private final RelationshipPolicy policy;

    public FavouriteService(FavouriteRepository favourites, BookingRepository bookings, MaidRepository maids,
                            CatalogueService catalogue, Clock clock, RelationshipPolicy policy) {
        this.favourites = favourites;
        this.bookings = bookings;
        this.maids = maids;
        this.catalogue = catalogue;
        this.clock = clock;
        this.policy = policy;
    }

    public List<FavouriteView> list(Principal me) {
        requireCustomer(me);
        return favourites.findByCustomer(me.accountId()).stream()
                .flatMap(f -> maids.findById(f.maidId()).map(m -> view(me.accountId(), m)).stream())
                .toList();
    }

    /**
     * Marks a professional the customer has had a paid visit with. 409 NOT_YOUR_PROFESSIONAL otherwise,
     * FAVOURITES_FULL at {@link RelationshipPolicy#maxFavourites()}. Marking one twice changes nothing.
     */
    public List<FavouriteView> add(Principal me, String maidId) {
        requireCustomer(me);
        if (lastBooking(me.accountId(), maidId).isEmpty()) {
            throw new ConflictException(Words.say("favourite.youCanKeepProfessional"),
                    "NOT_YOUR_PROFESSIONAL");
        }
        List<Favourite> current = favourites.findByCustomer(me.accountId());
        boolean already = current.stream().anyMatch(f -> f.maidId().equals(maidId));
        if (!already && current.size() >= policy.maxFavourites()) {
            throw new ConflictException("You can keep up to " + policy.maxFavourites()
                    + " favourites. Remove one first.", "FAVOURITES_FULL");
        }
        favourites.add(new Favourite(me.accountId(), maidId, clock.instant()));
        return list(me);
    }

    public List<FavouriteView> remove(Principal me, String maidId) {
        requireCustomer(me);
        favourites.remove(me.accountId(), maidId);
        return list(me);
    }

    private FavouriteView view(String customerId, Maid maid) {
        Optional<Booking> last = lastBooking(customerId, maid.id());
        return new FavouriteView(maid.id(), maid.name(), maid.rating(), maid.profile().reviewCount(),
                Labels.rating(maid.rating(), maid.profile().reviewCount()), maid.city(), maid.isListed(),
                last.map(FavouriteService::firstStart).orElse(null), last.map(Booking::id).orElse(null),
                last.map(b -> catalogue.tasksOf(b).stream().map(t -> new Item(t.serviceId(), t.minutes())).toList())
                        .orElse(List.of()));
    }

    /** The customer's latest booking with this professional that was paid for. */
    private Optional<Booking> lastBooking(String customerId, String maidId) {
        return bookings.findAll().stream()
                .filter(b -> b.customerId().equals(customerId) && b.maidId().equals(maidId))
                .filter(b -> b.occurrences().stream().anyMatch(o -> o.status() == OccurrenceStatus.CONFIRMED
                        || o.completedAt() != null))
                .max(Comparator.comparing(FavouriteService::firstStart));
    }

    private static Instant firstStart(Booking booking) {
        return booking.occurrences().stream().map(BookingOccurrence::slot).map(s -> s.start())
                .min(Comparator.naturalOrder()).orElse(booking.createdAt());
    }

    private static void requireCustomer(Principal me) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.CUSTOMER);
    }
}
