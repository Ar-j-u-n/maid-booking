package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.CouponRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.PassRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.payment.BalancePaymentStrategy;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentDetails;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.promo.Coupon;
import com.example.maidbooking.domain.promo.Pass;
import com.example.maidbooking.domain.rules.PassRules;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Coupons and the Pass: what a customer can use at checkout, and buying a Pass. Both take money off a visit's
 * services and the platform pays for it (see {@link Discount}).
 *
 * <p>Uses are read from the customer's bookings, never counted separately: a coupon or Pass visit counts while it
 * is held unpaid or paid, and comes back if the visit is cancelled or its hold runs out.
 */
public final class PromoService {

    /** A coupon as the checkout lists it. */
    public record Offer(String code, String title, String description, String conditions) {
    }

    /** A coupon in the admin portal, with how many visits have used it. */
    public record CouponLine(Coupon coupon, long used) {
    }

    /** What an admin sends to set up or change a coupon ({@code code} is the key and can't change). */
    public record CouponDraft(String code, String title, String description, Coupon.Kind kind, int amount,
                              Integer maxDiscount, int minOrder, Instant validFrom, Instant validUntil,
                              boolean firstBookingOnly, int perCustomer, boolean active) {
    }

    /** The coupon works on this cart: {@code off} comes off the services (before GST). */
    public record CouponUse(Coupon coupon, BigDecimal off) {
    }

    /** The Pass a customer has, with the visits it has left. */
    public record ActivePass(Pass pass, int visitsLeft) {
    }

    /** The Pass page: what it costs and, if the customer has one, how much is left. */
    public record PassStatus(PassRules terms, ActivePass current, String title, String caption) {
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final CouponRepository coupons;
    private final PassRepository passes;
    private final BookingRepository bookings;
    private final RuleBook rules;
    private final PaymentMethodStrategies methods;
    private final PaymentGateway gateway;
    private final IdempotencyStore<String> idempotency;
    private final AuditTrail audit;
    private final Clock clock;
    private final ZoneId zone;
    private final MaidLockManager locks;

    public PromoService(CouponRepository coupons, PassRepository passes, BookingRepository bookings, RuleBook rules,
                        PaymentMethodStrategies methods, PaymentGateway gateway, IdempotencyStore<String> idempotency,
                        AuditTrail audit, Clock clock, ZoneId zone, MaidLockManager locks) {
        this.coupons = coupons;
        this.passes = passes;
        this.bookings = bookings;
        this.rules = rules;
        this.methods = methods;
        this.gateway = gateway;
        this.idempotency = idempotency;
        this.audit = audit;
        this.clock = clock;
        this.zone = zone;
        this.locks = locks;
    }

    // ---- Coupons, for customers -------------------------------------------------------------------------------

    /** The coupons the customer can use now, newest first; for someone signed out, the ones open to everyone. */
    public List<Offer> offers(Principal me) {
        Instant now = clock.instant();
        return coupons.findAll().stream()
                .filter(c -> c.liveAt(now))
                .filter(c -> me == null ? !c.firstBookingOnly() : refusal(c, me.accountId(), now) == null)
                .map(c -> new Offer(c.code(), c.title(), c.description(), c.conditions()))
                .toList();
    }

    /**
     * Checks {@code code} for this customer and a services' total of {@code itemTotal}. Comes back as either the
     * use or, as a sentence the checkout can show, why it can't be used.
     */
    public Result check(Principal me, String code, BigDecimal itemTotal) {
        if (me == null) {
            return Result.refused(Words.say("promo.signUseCoupon"));
        }
        String wanted = code.strip().toUpperCase(Locale.ROOT);
        Optional<Coupon> found = coupons.findByCode(wanted);
        Instant now = clock.instant();
        if (found.isEmpty() || !found.get().active()) {
            return Result.refused(Words.say("promo.coupon.unknown", "code", wanted));
        }
        Coupon coupon = found.get();
        if (coupon.validFrom() != null && now.isBefore(coupon.validFrom())) {
            return Result.refused(Words.say("promo.coupon.later", "code", wanted,
                    "day", DAY.format(coupon.validFrom().atZone(zone))));
        }
        if (!coupon.liveAt(now)) {
            return Result.refused(Words.say("promo.coupon.ended", "code", wanted));
        }
        String refusal = refusal(coupon, me.accountId(), now);
        if (refusal != null) {
            return Result.refused(refusal);
        }
        if (itemTotal.compareTo(BigDecimal.valueOf(coupon.minOrder())) < 0) {
            return Result.refused(Words.say("promo.coupon.minOrder", "code", wanted,
                    "minimum", Labels.rupees(coupon.minOrder()),
                    "more", Labels.rupees(BigDecimal.valueOf(coupon.minOrder()).subtract(itemTotal))));
        }
        return new Result(new CouponUse(coupon, coupon.discountOn(itemTotal)), null);
    }

    /** A coupon check: {@code use}, or {@code problem} saying why not. */
    public record Result(CouponUse use, String problem) {
        static Result refused(String problem) {
            return new Result(null, problem);
        }
    }

    /** Why this customer can't use the coupon any more (used up, or not their first visit); null if they can. */
    private String refusal(Coupon coupon, String customerId, Instant now) {
        if (coupon.firstBookingOnly() && hasHadPaidVisit(customerId)) {
            return Words.say("promo.coupon.firstOnly", "code", coupon.code());
        }
        long used = visitsUsing(customerId, d -> d.is(Discount.Kind.COUPON, coupon.code()), now);
        if (used >= coupon.perCustomer()) {
            return coupon.perCustomer() == 1 ? Words.say("promo.coupon.used", "code", coupon.code())
                    : Words.say("promo.coupon.usedUp", "code", coupon.code(), "visits", coupon.perCustomer());
        }
        return null;
    }

    private boolean hasHadPaidVisit(String customerId) {
        return customerBookings(customerId)
                .flatMap(b -> b.occurrences().stream())
                .anyMatch(o -> o.status() == OccurrenceStatus.CONFIRMED || o.visitStarted());
    }

    /** Visits held unpaid or paid that carry a matching discount. */
    private long visitsUsing(String customerId, Predicate<Discount> matches, Instant now) {
        return customerBookings(customerId)
                .map(b -> b.expireLapsedHolds(now))
                .flatMap(b -> b.occurrences().stream())
                .filter(o -> o.discount() != null && matches.test(o.discount()))
                .filter(BookingOccurrence::isActive)
                .count();
    }

    // TODO(scale): reads every booking; a customer index on bookings would make this one query.
    private Stream<Booking> customerBookings(String customerId) {
        return bookings.findAll().stream().filter(b -> b.customerId().equals(customerId));
    }

    // ---- Coupons, for admins ----------------------------------------------------------------------------------

    public List<CouponLine> allCoupons(Principal admin) {
        admin.require(Role.ADMIN);
        Instant now = clock.instant();
        Map<String, Long> used = new HashMap<>();
        bookings.findAll().stream().map(b -> b.expireLapsedHolds(now)).flatMap(b -> b.occurrences().stream())
                .filter(o -> o.discount() != null && o.discount().kind() == Discount.Kind.COUPON)
                .filter(BookingOccurrence::isActive)
                .forEach(o -> used.merge(o.discount().ref(), 1L, Long::sum));
        return coupons.findAll().stream().map(c -> new CouponLine(c, used.getOrDefault(c.code(), 0L))).toList();
    }

    /**
     * Sets up a coupon, or changes one with the same code (it keeps when and by whom it was set up). Visits
     * already booked keep the discount they got.
     */
    public Coupon saveCoupon(Principal admin, CouponDraft draft) {
        admin.require(Role.ADMIN);
        Instant now = clock.instant();
        String code = draft.code() == null ? null : draft.code().strip().toUpperCase(Locale.ROOT);
        Optional<Coupon> before = code == null ? Optional.empty() : coupons.findByCode(code);
        Coupon coupon = new Coupon(code, draft.title(), draft.description(), draft.kind(), draft.amount(),
                draft.maxDiscount(), draft.minOrder(), draft.validFrom(), draft.validUntil(), draft.firstBookingOnly(),
                draft.perCustomer(), draft.active(),
                before.map(Coupon::createdAt).orElse(now), before.map(Coupon::createdBy).orElse(admin.accountId()));
        coupons.save(coupon);
        String change = before.isEmpty() ? "Added" : before.get().active() && !coupon.active() ? "Switched off"
                : !before.get().active() && coupon.active() ? "Switched on" : "Changed";
        audit.record(admin, "COUPON_SAVED", "coupon", coupon.code(), Map.of("change", change));
        return coupon;
    }

    // ---- The Pass ---------------------------------------------------------------------------------------------

    public PassStatus pass(Principal me) {
        requireCustomer(me);
        PassRules terms = rules.current().pass();
        Optional<ActivePass> current = activePass(me.accountId());
        if (current.isPresent()) {
            ActivePass active = current.get();
            return new PassStatus(terms, active, Words.say("promo.yourPass"),
                    Words.say("promo.pass.left", "visits", Labels.plural(active.visitsLeft(), "visit", "visits"),
                            "day", DAY.format(active.pass().expiresAt().atZone(zone))));
        }
        return new PassStatus(terms, null, Words.say("promo.getPass"), Words.say("promo.pass.terms",
                "visits", terms.visits(), "minutes", Labels.minutes(terms.maxMinutes()),
                "price", Labels.rupees(terms.price()), "days", terms.validityDays()));
    }

    /** The customer's Pass while it has visits and time left. */
    public Optional<ActivePass> activePass(String customerId) {
        Instant now = clock.instant();
        return passes.findByCustomer(customerId).stream()
                .filter(p -> p.liveAt(now))
                .map(p -> new ActivePass(p, p.visits() - (int) visitsUsing(customerId,
                        d -> d.is(Discount.Kind.PASS, p.id()), now)))
                .filter(a -> a.visitsLeft() > 0)
                .findFirst();
    }

    /**
     * Buys the Pass with UPI, a card or the balance (all simulated except the balance, which is real ledger
     * money). Once per key: a repeat returns the same Pass without charging again. One Pass at a time: 409
     * PASS_ALREADY_ACTIVE while one has visits left; 409 PASS_UNAVAILABLE when it isn't sold; 409
     * PAYMENT_DECLINED when the charge fails.
     */
    public Idempotent<PassStatus> buyPass(Principal me, PaymentMethod method, Map<String, String> details,
                                          IdempotencyKey key) {
        requireCustomer(me);
        if (method == null || method == PaymentMethod.WALLET) {
            throw ValidationException.field("method", Words.say("promo.payWithUpiCard"));
        }
        String fingerprint = Fingerprint.of("pass", me.accountId(), method, new PaymentDetails(details).values());
        // Under the customer's checkout lock: two purchases under different keys can't both find no Pass.
        Idempotent<String> outcome = Idempotent.run(idempotency, key, fingerprint, "Pass",
                () -> locks.withLock(CustomerLocks.checkout(me.accountId()), () -> {
            PassRules terms = rules.current().pass();
            if (!terms.enabled()) {
                throw new ConflictException(Words.say("promo.passIsnSaleRight"), "PASS_UNAVAILABLE");
            }
            if (activePass(me.accountId()).isPresent()) {
                throw new ConflictException(Words.say("promo.youAlreadyHavePass"), "PASS_ALREADY_ACTIVE");
            }
            Map<String, String> payWith = new HashMap<>(details == null ? Map.of() : details);
            if (method == PaymentMethod.BALANCE) {
                payWith.put(BalancePaymentStrategy.ACCOUNT, me.accountId());
            }
            ChargeRequest charge = methods.forMethod(method)
                    .prepareCharge(new PaymentDetails(payWith), terms.priceInRupees(), key);
            PaymentGateway.Response response = gateway.charge(charge);
            if (!response.approved()) {
                throw new ConflictException(Words.say("payment.declined", "reason", response.declineReason()),
                        "PAYMENT_DECLINED");
            }
            Instant now = clock.instant();
            Pass pass = passes.save(new Pass(UUID.randomUUID().toString(), me.accountId(), terms.visits(),
                    terms.maxMinutes(), terms.priceInRupees(), now, now.plus(Duration.ofDays(terms.validityDays())),
                    method.name(), response.reference()));
            audit.record(me, "PASS_BOUGHT", "pass", pass.id(),
                    Map.of("price", pass.price().toPlainString(), "method", method.name()));
            return pass.id();
        }));
        return new Idempotent<>(pass(me), outcome.replayed());
    }

    private static void requireCustomer(Principal me) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("promo.signSeeYourPass"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.CUSTOMER);
    }
}
