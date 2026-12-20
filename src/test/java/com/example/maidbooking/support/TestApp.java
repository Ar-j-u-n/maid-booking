package com.example.maidbooking.support;

import com.example.maidbooking.application.BalanceAwareGateway;
import com.example.maidbooking.application.WalletLedger;
import com.example.maidbooking.application.WalletService;
import com.example.maidbooking.domain.payment.BalancePaymentStrategy;
import com.example.maidbooking.infrastructure.persistence.InMemoryBookingChangeStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryLedgerRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryReferralRepository;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.CatalogueBook;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.infrastructure.content.ClasspathContentSource;
import com.example.maidbooking.infrastructure.persistence.InMemoryCatalogueRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryCouponRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryPassRepository;
import com.example.maidbooking.application.QuoteService;
import com.example.maidbooking.application.RuleBook;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.infrastructure.persistence.InMemoryRuleSetRepository;
import com.example.maidbooking.application.AvailabilityService;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.CancelCommand;
import com.example.maidbooking.application.CancellationResult;
import com.example.maidbooking.application.CancellationService;
import com.example.maidbooking.application.DaySlotService;
import com.example.maidbooking.application.Dispatcher;
import com.example.maidbooking.application.EarningsService;
import com.example.maidbooking.application.MaidSearchService;
import com.example.maidbooking.application.MaidService;
import com.example.maidbooking.application.PartnerJobService;
import com.example.maidbooking.application.VisitPhotoGate;
import com.example.maidbooking.application.PartnerService;
import com.example.maidbooking.application.PayCommand;
import com.example.maidbooking.application.PaymentOutcome;
import com.example.maidbooking.application.PaymentService;
import com.example.maidbooking.application.PromoService;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.BookingStrategies;
import com.example.maidbooking.domain.booking.InstantBookingStrategy;
import com.example.maidbooking.domain.booking.RecurrenceRule;
import com.example.maidbooking.domain.booking.RecurringBookingStrategy;
import com.example.maidbooking.domain.booking.ScheduledBookingStrategy;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.discovery.StandardMaidFilters;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.payment.CardPaymentStrategy;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.UpiPaymentStrategy;
import com.example.maidbooking.domain.payment.WalletPaymentStrategy;
import com.example.maidbooking.infrastructure.lock.PerMaidLockManager;
import com.example.maidbooking.infrastructure.persistence.InMemoryBookingRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryIdempotencyStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryMaidRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryPaymentRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** The whole application wired by hand with in-memory adapters, a settable clock and a hookable gateway. */
public final class TestApp {

    public final MutableClock clock = new MutableClock(Fixtures.NOW);
    public final InMemoryMaidRepository maids = new InMemoryMaidRepository();
    public final InMemoryBookingRepository bookings = new InMemoryBookingRepository();
    public final InMemoryPaymentRepository payments = new InMemoryPaymentRepository();
    public final InMemoryIdempotencyStore<String> idempotency = new InMemoryIdempotencyStore<>();
    public static final Duration HOLD = Duration.ofMinutes(10);
    public final HookedGateway gateway = new HookedGateway();
    public final PerMaidLockManager locks = new PerMaidLockManager();
    public final InMemoryAuditLog auditLog = new InMemoryAuditLog();
    public final InMemoryRuleSetRepository ruleSets = new InMemoryRuleSetRepository();
    public final RuleBook rules = new RuleBook(ruleSets, clock, RuleSet::standard, new AuditTrail(auditLog, clock));
    public final InMemoryCatalogueRepository catalogueVersions = new InMemoryCatalogueRepository();
    public final CatalogueBook catalogueBook = new CatalogueBook(catalogueVersions, clock,
            new ClasspathContentSource()::catalogue, new AuditTrail(auditLog, clock));
    public final CatalogueService catalogue = new CatalogueService(catalogueBook);
    public final InMemoryLedgerRepository ledgerEntries = new InMemoryLedgerRepository();
    public final InMemoryReferralRepository referrals = new InMemoryReferralRepository();
    public final WalletLedger ledger = new WalletLedger(ledgerEntries, rules, locks, clock);
    /** What payments and refunds go through: the balance for BALANCE, the hookable gateway for the rest. */
    public final BalanceAwareGateway paymentGateway = new BalanceAwareGateway(gateway, ledger);

    public final AvailabilityService availability = new AvailabilityService(bookings, clock);
    public final MaidService maidService = new MaidService(maids, availability);
    public final MaidSearchService searchService =
            new MaidSearchService(maids, availability, StandardMaidFilters.all());
    public final BookingService bookingService = new BookingService(maids, bookings,
            new BookingStrategies(List.of(new InstantBookingStrategy(), new ScheduledBookingStrategy(),
                    new RecurringBookingStrategy(Duration.ofDays(90)))),
            locks, clock, new InMemoryIdempotencyStore<>(), HOLD, rules);
    public final PaymentService paymentService = new PaymentService(bookings, payments, idempotency,
            new PaymentMethodStrategies(List.of(new CardPaymentStrategy(), new UpiPaymentStrategy(),
                    new WalletPaymentStrategy(), new BalancePaymentStrategy())),
            paymentGateway, locks, clock);
    public final CancellationService cancellationService = new CancellationService(bookings, payments,
            paymentGateway, rules, locks, clock, new InMemoryIdempotencyStore<>(), ledger);
    public final DaySlotService daySlots = new DaySlotService(maids, availability, StandardMaidFilters.all(),
            rules, clock, Fixtures.IST);
    public static final int COMMISSION_PERCENT = 20;
    public final PartnerService partnerService = new PartnerService(maids, locks);
    public final Dispatcher dispatcher = new Dispatcher(maids, bookings, payments, paymentGateway, locks, availability,
            rules, new AuditTrail(auditLog, clock), clock, Fixtures.IST);
    /** "On my way" and "I've arrived", shared by the partner job service and the booking changes under test. */
    public final InMemoryBookingChangeStore changeStore = new InMemoryBookingChangeStore();
    public final PartnerJobService partnerJobs = new PartnerJobService(maids, bookings, payments, dispatcher, locks,
            clock, rules, changeStore, VisitPhotoGate.OPEN);
    public final WalletService wallets = new WalletService(ledger, referrals, bookings,
            new PaymentMethodStrategies(List.of(new CardPaymentStrategy(), new UpiPaymentStrategy())), gateway,
            new InMemoryIdempotencyStore<>(), new AuditTrail(auditLog, clock), clock);

    {
        partnerJobs.onVisitCompleted(wallets::visitCompleted);
    }
    public final EarningsService earningsService = new EarningsService(partnerJobs, clock, Fixtures.IST);

    public final QuoteService quotes = new QuoteService(maids, rules, clock);

    public final InMemoryCouponRepository coupons = new InMemoryCouponRepository();
    public final InMemoryPassRepository passes = new InMemoryPassRepository();
    public final PromoService promos = new PromoService(coupons, passes, bookings, rules,
            new PaymentMethodStrategies(List.of(new CardPaymentStrategy(), new UpiPaymentStrategy(),
                    new WalletPaymentStrategy(), new BalancePaymentStrategy())),
            paymentGateway, new InMemoryIdempotencyStore<>(), new AuditTrail(auditLog, clock), clock, Fixtures.IST,
            locks);

    public Maid add(Maid maid) {
        return maids.save(maid);
    }

    public Booking bookScheduled(Maid maid, String from, String to) {
        return bookingService.book(BookingRequest.scheduled(maid.id(), "cust-1", Skill.CLEANING,
                Fixtures.ist(from), Fixtures.ist(to)));
    }

    public Booking bookRecurring(Maid maid, String from, String to, RecurrenceRule rule) {
        return bookingService.book(BookingRequest.recurring(maid.id(), "cust-1", Skill.CLEANING,
                Fixtures.ist(from), Fixtures.ist(to), rule));
    }

    public PaymentOutcome payUpi(Booking booking, String occurrenceId, String key) {
        return paymentService.pay(new PayCommand(booking.id(), occurrenceId, PaymentMethod.UPI,
                Map.of("vpa", "asha.customer@okbank"), new IdempotencyKey(key)));
    }

    public CancellationResult cancel(Booking booking, CancellationScope scope, String occurrenceId) {
        return cancellationService.cancel(new CancelCommand(booking.id(), scope, occurrenceId));
    }

    public Booking reload(Booking booking) {
        return bookingService.get(booking.id());
    }
}
