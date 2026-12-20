package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.CustomerDetails;
import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Books a cart: checks it against the customer's address, the time and the rules, prices every visit the same way
 * the quote did, and hands {@link BookingService} the plan and the professionals to try, best first.
 */
final class CartCheckout {

    private final CartReader reader;
    private final CartBilling billing;
    private final CartPromos promos;
    private final CartTimes times;
    private final AddressService addresses;
    private final AccountRepository accounts;
    private final BookingService bookings;
    private final AvailabilityService availability;
    private final RuleBook rules;
    private final ZoneId zone;

    CartCheckout(CartReader reader, CartBilling billing, CartPromos promos, CartTimes times, AddressService addresses,
                 AccountRepository accounts, BookingService bookings, AvailabilityService availability,
                 RuleBook rules, ZoneId zone) {
        this.reader = reader;
        this.billing = billing;
        this.promos = promos;
        this.times = times;
        this.addresses = addresses;
        this.accounts = accounts;
        this.bookings = bookings;
        this.availability = availability;
        this.rules = rules;
        this.zone = zone;
    }

    /**
     * Books the cart for the signed-in customer at one of their addresses: the server picks a professional who
     * is free for the whole visit, has every skill, works in the city, from the same area first, then by rating,
     * then by fewest visits that day. 409 NO_PROFESSIONAL when nobody can take it. The booking is held unpaid for
     * the usual hold; pay it with the payments call.
     */
    Idempotent<Booking> book(Principal me, CartService.BookRequest request, IdempotencyKey key) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("cart.book.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.CUSTOMER);
        if (request.addressId() == null || request.addressId().isBlank()) {
            throw ValidationException.field("addressId", Words.say("cart.book.address"));
        }
        String fingerprint = Fingerprint.of(me.accountId(), request);
        return bookings.bookCart(me.accountId(), () -> plan(me, request), fingerprint, key);
    }

    private BookingService.CartPlan plan(Principal me, CartService.BookRequest request) {
        Address address = addresses.get(me, request.addressId());
        if (address.city() == null) {
            throw ValidationException.field("addressId", Words.say("cart.book.addressCity"));
        }
        City city = Cities.byId(address.city()).orElseThrow();
        if (request.city() != null && !request.city().isBlank()
                && !CatalogueService.city(request.city()).id().equals(city.id())) {
            throw ValidationException.field("city", Words.say("cart.book.otherCity", "city", city.name()));
        }
        Cart cart = reader.read(city.id(), request.items());
        List<Maid> candidates = reader.candidates(cart);
        if (reader.tooBig(cart)) {
            throw ValidationException.field("items", reader.problem(cart, candidates));
        }
        if (candidates.isEmpty()) {
            throw new ConflictException(reader.problem(cart, candidates), "NO_PROFESSIONAL");
        }
        RuleSet current = rules.current();
        CartService.Mode mode = request.mode() == null ? CartService.Mode.INSTANT : request.mode();
        int visits = CartRepeats.of(request.repeat(), true);
        if (visits > 1 && mode != CartService.Mode.SCHEDULED) {
            throw ValidationException.field("repeat", Words.say("cart.repeat.needsTime"));
        }
        int visit = cart.visitMinutes();
        TimeSlot slot;
        TimeSlot mustBeFree;
        String noneFree;
        if (mode == CartService.Mode.INSTANT) {
            CartTimes.InstantPlan instant = times.instantNow(visit, current);
            if (!instant.inHours()) {
                throw new ConflictException(Words.say("cart.instant.closed", "caption", instant.closedCaption()),
                        "INSTANT_UNAVAILABLE");
            }
            slot = instant.slot();
            mustBeFree = instant.mustBeFree();
            noneFree = Words.say("cart.instant.allBusy");
        } else {
            slot = times.scheduledSlot(request.start(), visit, current.slots());
            mustBeFree = slot;
            noneFree = Words.say("cart.book.taken", "time", Labels.time(slot.start().atZone(zone).toLocalTime()));
        }
        Map<String, List<TimeSlot>> busy = times.busyDuring(candidates, mustBeFree);
        boolean boosted = switch (CartTimes.reach(candidates, busy, slot, mustBeFree, current.pricing())) {
            case FREE, NONE -> false; // NONE: placing it says nobody is free, as before
            case BOOSTED -> {
                if (!request.agreesToBoost()) {
                    throw new ConflictException(Words.say("cart.book.boostNeeded",
                            "time", Labels.time(slot.start().atZone(zone).toLocalTime()),
                            "amount", Labels.rupees(current.pricing().boost())), "BOOST_NEEDED");
                }
                yield true;
            }
        };
        CartPromos.Promos promo = promos.promos(me, cart, request.coupon(), request.usePass(), visits, true);
        List<BookingOccurrence> planned = new ArrayList<>();
        ZonedDateTime firstStart = slot.start().atZone(zone);
        for (int i = 0; i < visits; i++) {
            TimeSlot weekly = TimeSlot.starting(firstStart.plusWeeks(i).toInstant(), Duration.ofMinutes(visit));
            CartBilling.Bill bill = billing.bill(cart, weekly.start(), request.tip(), boosted, current.pricing(),
                    promo.offers().get(i));
            planned.add(BookingOccurrence.pending(weekly, bill.total(), bill.surchargeAmount(), bill.tip(),
                    bill.boost(), bill.discountRecord()));
        }
        List<BookingTask> tasks = cart.items().stream()
                .map(p -> new BookingTask(p.item().id(), p.item().name(), p.minutes(), p.item().skill()))
                .toList();
        LocalDate day = slot.start().atZone(zone).toLocalDate();
        List<Maid> ordered = preferFirst(new MaidRanking(availability, zone)
                .rank(candidates, m -> m.servesLocality(address.area()), day), request.preferredMaidId());
        BookingType type = visits > 1 ? BookingType.RECURRING
                : mode == CartService.Mode.INSTANT ? BookingType.INSTANT : BookingType.SCHEDULED;
        return new BookingService.CartPlan(ordered, type, planned, mustBeFree, tasks, boosted, current.version(),
                me.accountId(), customerDetails(me, address),
                visits > 1 ? Words.say("cart.book.weeklyTaken") : noneFree);
    }

    /** The professional the customer asked for is tried first, if they can take it at all; then the usual order. */
    static List<Maid> preferFirst(List<Maid> ordered, String preferredMaidId) {
        if (preferredMaidId == null) {
            return ordered;
        }
        List<Maid> result = new ArrayList<>(ordered);
        for (int i = 0; i < result.size(); i++) {
            if (result.get(i).id().equals(preferredMaidId)) {
                result.add(0, result.remove(i));
                break;
            }
        }
        return result;
    }

    private CustomerDetails customerDetails(Principal me, Address address) {
        Account account = accounts.findById(me.accountId()).orElse(null);
        String name = account == null || account.name() == null || account.name().length() < 2
                || account.name().chars().anyMatch(Character::isDigit) ? "Customer" : account.name();
        String mobile = account == null ? null : account.mobile();
        if (mobile == null) {
            return null;
        }
        StringBuilder line = new StringBuilder(AddressText.subtitle(address));
        if (address.landmark() != null) {
            line.append(" (").append(address.landmark()).append(')');
        }
        line.append(' ').append(address.pincode());
        String text = line.length() > 300 ? line.substring(0, 300) : line.toString();
        // The address's map point, when the customer placed one: their map while the professional is on the way.
        return new CustomerDetails(name, mobile, text, address.lat(), address.lng());
    }
}
