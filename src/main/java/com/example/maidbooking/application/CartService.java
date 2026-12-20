package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * The Pronto-style cart: the customer adds tasks (catalogue services, each for a length), sees the bill, picks
 * Instant or a time, and the server books one professional who can do every task.
 *
 * <p>This class is the cart's front door and holds the shapes the HTTP API returns; the work is done by its
 * collaborators, each one job:
 * <ul>
 *   <li>{@link CartReader}: the app's lines into a priced {@link Cart}, and who could take it;</li>
 *   <li>{@link CartBilling}: the bill for one visit;</li>
 *   <li>{@link CartPromos}: coupons and the Pass;</li>
 *   <li>{@link CartTimes}: Instant, the times on offer, and who is free when;</li>
 *   <li>{@link CartQuotes}: the checkout's bill;</li>
 *   <li>{@link CartCheckout}: booking it.</li>
 * </ul>
 */
public final class CartService {

    public enum Mode { INSTANT, SCHEDULED }

    /** One cart line as the app keeps it. */
    public record Item(String serviceId, Integer minutes) {
    }

    /** The most services and minutes one visit can have. */
    public record Limits(int maxItems, int maxMinutes) {
    }

    /**
     * {@code boostPaise}: set when nobody is free at that time in their usual hours, so the price includes a boost
     * (also a line in {@code lines}); booking it then needs {@code boost: true}. {@code total} is for every visit
     * when the cart repeats weekly.
     */
    public record QuoteView(Summary summary, List<ItemView> items, List<Line> lines, Total total, String savings,
                            Tips tips, About about, String problem, Long boostPaise, PromoView promo,
                            RepeatView repeat, PreferredView preferred) {

        public QuoteView(Summary summary, List<ItemView> items, List<Line> lines, Total total, String savings,
                         Tips tips, About about, String problem, Long boostPaise, PromoView promo,
                         RepeatView repeat) {
            this(summary, items, lines, total, savings, tips, about, problem, boostPaise, promo, repeat, null);
        }
    }

    /**
     * The professional the customer asked for (a favourite): {@code free} is null until a time is picked, then
     * whether they are free for it; {@code note} says what happens.
     */
    public record PreferredView(String maidId, String name, Boolean free, String note) {
    }

    /**
     * What the customer asks the bill for. {@code coupon}: a code to try; {@code usePass}: take the visit off their
     * Pass; {@code repeat}: how many weekly visits (1, the default, for one visit).
     */
    public record Ask(String city, List<Item> items, Mode mode, Instant start, BigDecimal tip, String coupon,
                      Boolean usePass, Integer repeat, String preferredMaidId) {

        public Ask(String city, List<Item> items, Mode mode, Instant start, BigDecimal tip, String coupon,
                   Boolean usePass, Integer repeat) {
            this(city, items, mode, start, tip, coupon, usePass, repeat, null);
        }
    }

    /**
     * Coupons and the Pass on the bill. {@code coupon}: the code taken off, with {@code couponNote} saying how much;
     * {@code couponProblem}: why the code asked for wasn't taken off. {@code pass}: null when signed out.
     */
    public record PromoView(String coupon, String couponNote, String couponProblem, PassLine pass) {
    }

    /**
     * The Pass at checkout. {@code owned}: the customer has one with visits left; {@code applied}: it pays this
     * cart's services; {@code problem}: why it can't, when asked to.
     */
    public record PassLine(boolean owned, boolean applied, String title, String caption, String problem) {
    }

    /** Weekly repeats: {@code visits} as asked (1 for a single visit), what that means, and the choices. */
    public record RepeatView(int visits, String label, String note, List<RepeatOption> options) {
    }

    public record RepeatOption(int visits, String label) {
    }

    public record Summary(String title, String subtitle, String durationLabel, int totalMinutes) {
    }

    public record ItemView(String serviceId, String name, String image, int minutes, String minutesLabel,
                           String priceLabel, String mrpLabel, boolean canAdd, boolean canRemove) {
    }

    public record Line(String label, String value, String strike, String info) {
    }

    public record Total(String label, String value, long paise) {
    }

    public record Tips(String title, String subtitle, List<TipOption> options) {
    }

    public record TipOption(int amount, String label, String tag) {
    }

    public record About(String title, String caption) {
    }

    /** {@code boosted}: only someone outside their usual hours is free, so booking it now adds the boost. */
    public record InstantView(boolean available, String title, String caption, boolean boosted) {

        public InstantView(boolean available, String title, String caption) {
            this(available, title, caption, false);
        }
    }

    /** {@code boostNote}: what a time tagged with a boost means, when any is shown; null otherwise. */
    public record SlotsView(InstantView instant, String notice, List<DayView> days, String note, String boostNote) {
    }

    public record DayView(LocalDate date, String label, List<PeriodView> periods) {
    }

    public record PeriodView(String id, String label, List<SlotView> slots) {
    }

    public record SlotView(Instant start, String label, String tag) {
    }

    /**
     * What the customer sends to book the cart. {@code boost}: they agree to pay the boost if nobody is free in
     * their usual hours (as the quote showed); without it such a booking is refused with BOOST_NEEDED.
     */
    public record BookRequest(String addressId, String city, List<Item> items, Mode mode, Instant start,
                              BigDecimal tip, Boolean boost, String coupon, Boolean usePass, Integer repeat,
                              String preferredMaidId) {

        public BookRequest(String addressId, String city, List<Item> items, Mode mode, Instant start, BigDecimal tip,
                           Boolean boost, String coupon, Boolean usePass, Integer repeat) {
            this(addressId, city, items, mode, start, tip, boost, coupon, usePass, repeat, null);
        }

        public BookRequest(String addressId, String city, List<Item> items, Mode mode, Instant start, BigDecimal tip,
                           Boolean boost) {
            this(addressId, city, items, mode, start, tip, boost, null, null, null);
        }

        public BookRequest(String addressId, String city, List<Item> items, Mode mode, Instant start, BigDecimal tip) {
            this(addressId, city, items, mode, start, tip, null);
        }

        boolean agreesToBoost() {
            return Boolean.TRUE.equals(boost);
        }
    }

    private final Limits limits;
    private final CartTimes times;
    private final CartQuotes quotes;
    private final CartCheckout checkout;

    public CartService(CatalogueService catalogue, MaidRepository maids, AvailabilityService availability,
                       AddressService addresses, AccountRepository accounts, BookingService bookings, RuleBook rules,
                       PromoService promos, Clock clock, ZoneId zone, Limits limits) {
        this.limits = limits;
        CartReader reader = new CartReader(catalogue, maids, limits);
        CartBilling billing = new CartBilling(zone);
        CartPromos offers = new CartPromos(promos, rules);
        this.times = new CartTimes(reader, catalogue, maids, availability, rules, clock, zone);
        this.quotes = new CartQuotes(reader, billing, offers, times, maids, rules, zone, limits);
        this.checkout = new CartCheckout(reader, billing, offers, times, addresses, accounts, bookings, availability,
                rules, zone);
    }

    public Limits limits() {
        return limits;
    }

    /** The bill for one visit, signed out, with no coupon or Pass. */
    public QuoteView quote(String city, List<Item> items, Mode mode, Instant start, BigDecimal tip) {
        return quote(null, new Ask(city, items, mode, start, tip, null, null, null));
    }

    /**
     * The bill for the cart: one visit, or every weekly visit when it repeats. Something that stops it being booked
     * as it is comes back as {@code problem}; a coupon or Pass that can't be used, in {@code promo}.
     */
    public QuoteView quote(Principal me, Ask ask) {
        return quotes.quote(me, ask);
    }

    /** Instant, and the times on offer over the booking window, by day and part of the day. */
    public SlotsView slots(String city, String area, List<Item> items) {
        return times.slots(city, items);
    }

    /**
     * Instant for the home screen: open when it is service hours and any professional in the city is free for a
     * short visit now.
     */
    public InstantView instantFor(String cityId) {
        return times.instantFor(cityId);
    }

    /**
     * Books the cart for the signed-in customer at one of their addresses: the server picks a professional who
     * is free for the whole visit, has every skill, works in the city, from the same area first, then by rating,
     * then by fewest visits that day. 409 NO_PROFESSIONAL when nobody can take it. The booking is held unpaid for
     * the usual hold; pay it with the payments call.
     */
    public Idempotent<Booking> book(Principal me, BookRequest request, IdempotencyKey key) {
        return checkout.book(me, request, key);
    }

    /** The visit's length: the tasks' minutes added up, rounded up to 30. */
    public static int visitMinutes(int totalMinutes) {
        return CartTimes.visitMinutes(totalMinutes);
    }
}
