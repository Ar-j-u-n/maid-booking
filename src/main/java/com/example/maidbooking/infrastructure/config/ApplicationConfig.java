package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.port.PayoutAccountRepository;
import com.example.maidbooking.application.AccountService;
import com.example.maidbooking.application.BootstrapService;
import com.example.maidbooking.application.CartService;
import com.example.maidbooking.application.CatalogueBook;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.application.HomeService;
import com.example.maidbooking.application.port.BookingChangeStore;
import com.example.maidbooking.application.port.CatalogueRepository;
import com.example.maidbooking.application.port.CouponRepository;
import com.example.maidbooking.application.port.PassRepository;
import com.example.maidbooking.application.port.ContentSource;
import com.example.maidbooking.infrastructure.content.ClasspathContentSource;
import com.example.maidbooking.application.AddressService;
import com.example.maidbooking.application.CityService;
import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.application.port.WaitlistRepository;
import com.example.maidbooking.application.AdminService;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.AuthService;
import com.example.maidbooking.application.AvailabilityService;
import com.example.maidbooking.application.BalanceAwareGateway;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.CancellationService;
import com.example.maidbooking.application.DaySlotService;
import com.example.maidbooking.application.Dispatcher;
import com.example.maidbooking.application.EarningsService;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.infrastructure.dispatch.UnansweredJobSweeper;
import com.example.maidbooking.application.MaidSearchService;
import com.example.maidbooking.application.MaidService;
import com.example.maidbooking.application.PartnerJobService;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.application.PartnerOnboardingService;
import com.example.maidbooking.application.PartnerService;
import com.example.maidbooking.application.PaymentService;
import com.example.maidbooking.application.PromoService;
import com.example.maidbooking.application.PayoutService;
import com.example.maidbooking.application.QuoteService;
import com.example.maidbooking.application.RuleBook;
import com.example.maidbooking.application.WalletLedger;
import com.example.maidbooking.application.WalletService;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.LedgerRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.application.port.ReferralRepository;
import com.example.maidbooking.application.port.RuleSetRepository;
import com.example.maidbooking.domain.booking.BookingStrategies;
import com.example.maidbooking.domain.booking.BookingStrategy;
import com.example.maidbooking.domain.discovery.MaidFilterStrategy;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.payment.PaymentMethodStrategy;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.infrastructure.lock.PerMaidLockManager;
import com.example.maidbooking.infrastructure.payment.MockPaymentGateway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires adapters into the use cases. Storage (repositories and idempotency keys) comes from
 * {@link StorageConfig}, chosen by {@code storage.kind}; the gateway and lock implementations are chosen here.
 */
@Configuration
public class ApplicationConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** The simulated card, UPI and e-wallet provider. */
    @Bean
    public PaymentGateway externalGateway() {
        return new MockPaymentGateway();
    }

    /** Moves money in customers' balances. */
    @Bean
    public WalletLedger walletLedger(LedgerRepository ledger, RuleBook rules, MaidLockManager locks, Clock clock) {
        return new WalletLedger(ledger, rules, locks, clock);
    }

    /** What payments and refunds use: the balance for BALANCE payments, the external provider for the rest. */
    @Bean
    @Primary
    public PaymentGateway paymentGateway(@Qualifier("externalGateway") PaymentGateway external, WalletLedger ledger) {
        return new BalanceAwareGateway(external, ledger);
    }

    /** Top-ups, referrals and admin corrections; a completed visit may pay a referral reward. */
    @Bean
    public WalletService walletService(WalletLedger ledger, ReferralRepository referrals, BookingRepository bookings,
                                       List<PaymentMethodStrategy> methods,
                                       @Qualifier("externalGateway") PaymentGateway external,
                                       StorageConfig.IdempotencyStores idempotency, AuditTrail audit, Clock clock,
                                       PartnerJobService jobs) {
        WalletService wallet = new WalletService(ledger, referrals, bookings, new PaymentMethodStrategies(methods),
                external, idempotency.topUps(), audit, clock);
        jobs.onVisitCompleted(wallet::visitCompleted);
        return wallet;
    }

    /** In one process. With PostgreSQL, {@code PlatformConfig} locks across servers instead. */
    @Bean
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    public MaidLockManager maidLockManager() {
        return new PerMaidLockManager();
    }

    @Bean
    public AvailabilityService availabilityService(BookingRepository bookings, Clock clock) {
        return new AvailabilityService(bookings, clock);
    }

    @Bean
    public MaidService maidService(MaidRepository maids, AvailabilityService availability) {
        return new MaidService(maids, availability);
    }

    /** Receives every MaidFilterStrategy bean: a new filter is a new bean, nothing else. */
    @Bean
    public MaidSearchService maidSearchService(MaidRepository maids, AvailabilityService availability,
                                               List<MaidFilterStrategy> filters) {
        return new MaidSearchService(maids, availability, filters);
    }

    /**
     * The business rules. When none are stored yet, version 1 is made from the settings the service has always
     * read ({@code booking.min-lead-minutes}, {@code cancellation.*}, {@code partner.commission-percent}); after
     * that, admins publish new versions and those settings no longer apply.
     */
    @Bean
    public RuleBook ruleBook(RuleSetRepository repository, Clock clock, AuditTrail audit,
                             @Value("${booking.min-lead-minutes:30}") int minLeadMinutes,
                             @Value("${cancellation.full-refund-notice-hours:24}") int fullHours,
                             @Value("${cancellation.partial-refund-notice-hours:2}") int partialHours,
                             @Value("${cancellation.partial-refund-percent:50}") int partialPercent,
                             @Value("${partner.commission-percent:20}") int commissionPercent) {
        return new RuleBook(repository, clock,
                () -> RuleSet.standard(minLeadMinutes, fullHours, partialHours, partialPercent, commissionPercent), audit);
    }

    @Bean
    public QuoteService quoteService(MaidRepository maids, RuleBook rules, Clock clock) {
        return new QuoteService(maids, rules, clock);
    }

    /** Open visits for the customer app; "today" for a search is read in {@code booking.market-zone}. */
    @Bean
    public DaySlotService daySlotService(MaidRepository maids, AvailabilityService availability,
                                         List<MaidFilterStrategy> filters, Clock clock, RuleBook rules,
                                         @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new DaySlotService(maids, availability, filters, rules, clock, ZoneId.of(marketZone));
    }

    @Bean
    public BookingService bookingService(MaidRepository maids, BookingRepository bookings,
                                         List<BookingStrategy> strategies, MaidLockManager locks, Clock clock,
                                         StorageConfig.IdempotencyStores idempotency, RuleBook rules,
                                         @Value("${booking.hold-minutes:10}") long holdMinutes) {
        return new BookingService(maids, bookings, new BookingStrategies(strategies), locks, clock,
                idempotency.bookings(), Duration.ofMinutes(holdMinutes), rules);
    }

    @Bean
    public PaymentService paymentService(BookingRepository bookings, PaymentRepository payments,
                                         StorageConfig.IdempotencyStores idempotency,
                                         List<PaymentMethodStrategy> methods,
                                         PaymentGateway gateway, MaidLockManager locks, Clock clock) {
        return new PaymentService(bookings, payments, idempotency.payments(), new PaymentMethodStrategies(methods),
                gateway, locks, clock);
    }

    @Bean
    public CancellationService cancellationService(BookingRepository bookings, PaymentRepository payments,
                                                   PaymentGateway gateway, RuleBook rules,
                                                   MaidLockManager locks, Clock clock,
                                                   StorageConfig.IdempotencyStores idempotency, WalletLedger ledger) {
        return new CancellationService(bookings, payments, gateway, rules, locks, clock,
                idempotency.cancellations(), ledger);
    }

    @Bean
    public PartnerService partnerService(MaidRepository maids, MaidLockManager locks) {
        return new PartnerService(maids, locks);
    }

    /** The professional's jobs and visits; payouts keep each booking's commission for the platform. */
    @Bean
    public PartnerJobService partnerJobService(MaidRepository maids, BookingRepository bookings,
                                               PaymentRepository payments, Dispatcher dispatcher,
                                               MaidLockManager locks, Clock clock, RuleBook rules,
                                               BookingChangeStore progress, VisitPhotoService photos) {
        return new PartnerJobService(maids, bookings, payments, dispatcher, locks, clock, rules, progress, photos);
    }

    /** Tells signed-in apps at once when a booking of theirs changes (GET /api/v1/events). */
    @Bean
    public LiveUpdates liveUpdates(ObjectProvider<LiveUpdates.Relay> relay) {
        // Between servers when one is configured (PlatformConfig: PostgreSQL); otherwise in this process.
        return new LiveUpdates(relay.getIfAvailable(LiveUpdates::localRelay));
    }

    /** Checks for unanswered jobs every {@code dispatch.sweep-seconds}; 0 turns it off (the tests do). */
    @Bean
    @ConditionalOnExpression("${dispatch.sweep-seconds:60} > 0")
    public UnansweredJobSweeper unansweredJobSweeper(Dispatcher dispatcher,
                                                     @Value("${dispatch.sweep-seconds:60}") long seconds) {
        return new UnansweredJobSweeper(dispatcher, seconds);
    }

    /** Hands a booking on when its professional declines, gives it up or doesn't answer in time. */
    @Bean
    public Dispatcher dispatcher(MaidRepository maids, BookingRepository bookings, PaymentRepository payments,
                                 PaymentGateway gateway, MaidLockManager locks, AvailabilityService availability,
                                 RuleBook rules, AuditTrail audit, Clock clock,
                                 @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new Dispatcher(maids, bookings, payments, gateway, locks, availability, rules, audit, clock,
                ZoneId.of(marketZone));
    }

    /** Earnings by visit date, read in {@code booking.market-zone}. */
    @Bean
    public EarningsService earningsService(PartnerJobService jobs, Clock clock,
                                           @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new EarningsService(jobs, clock, ZoneId.of(marketZone));
    }

    /** Joining from the partner app: the application and where its review stands. */
    @Bean
    public PartnerOnboardingService partnerOnboardingService(AccountRepository accounts, MaidRepository maids,
                                                             MaidLockManager locks, AuditLog auditLog,
                                                             AuditTrail audit, Clock clock,
                                                             @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new PartnerOnboardingService(accounts, maids, locks, auditLog, audit, clock, ZoneId.of(marketZone));
    }

    /** The professional's statement and simulated payouts to their UPI. */
    @Bean
    public PayoutService payoutService(EarningsService earnings, LedgerRepository ledger, MaidLockManager locks,
                                       AuditTrail audit, PayoutAccountRepository payoutAccounts, Clock clock,
                                       @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new PayoutService(earnings, ledger, locks, audit, payoutAccounts, clock, ZoneId.of(marketZone));
    }

    /** The city list, finding a place's city, and the waitlist for cities we don't serve yet. */
    @Bean
    public CityService cityService(MaidRepository maids, WaitlistRepository waitlist, AuditTrail audit, Clock clock) {
        return new CityService(maids, waitlist, audit, clock);
    }

    /** Customers' saved addresses. */
    @Bean
    public AddressService addressService(AddressRepository addresses, MaidLockManager locks, AuditTrail audit,
                                         Clock clock) {
        return new AddressService(addresses, locks, audit, clock);
    }

    /** The catalogue and the apps' words, read from {@code content/} on the classpath. */
    @Bean
    public ContentSource contentSource() {
        return new ClasspathContentSource();
    }

    @Bean
    public CatalogueBook catalogueBook(CatalogueRepository repository, ContentSource content, Clock clock,
                                       AuditTrail audit) {
        return new CatalogueBook(repository, clock, content::catalogue, audit);
    }

    @Bean
    public CatalogueService catalogueService(CatalogueBook book) {
        return new CatalogueService(book);
    }

    /** The cart: limits from {@code cart.*}; days and times read in {@code booking.market-zone}. */
    /** Coupons and the Pass; a Pass is paid through the same gateway as visits, so Money works too. */
    @Bean
    public PromoService promoService(CouponRepository coupons, PassRepository passes, BookingRepository bookings,
                                     RuleBook rules, List<PaymentMethodStrategy> methods, PaymentGateway gateway,
                                     StorageConfig.IdempotencyStores idempotency, AuditTrail audit, Clock clock,
                                     @Value("${booking.market-zone:Asia/Kolkata}") String marketZone,
                                     MaidLockManager locks) {
        return new PromoService(coupons, passes, bookings, rules, new PaymentMethodStrategies(methods), gateway,
                idempotency.passes(), audit, clock, ZoneId.of(marketZone), locks);
    }

    @Bean
    public CartService cartService(CatalogueService catalogue, MaidRepository maids, AvailabilityService availability,
                                   AddressService addresses, AccountRepository accounts, BookingService bookings,
                                   RuleBook rules, PromoService promos, Clock clock,
                                   @Value("${booking.market-zone:Asia/Kolkata}") String marketZone,
                                   @Value("${cart.max-items:8}") int maxItems,
                                   @Value("${cart.max-minutes:240}") int maxMinutes) {
        return new CartService(catalogue, maids, availability, addresses, accounts, bookings, rules, promos, clock,
                ZoneId.of(marketZone), new CartService.Limits(maxItems, maxMinutes));
    }

    @Bean
    public HomeService homeService(CatalogueService catalogue, CartService cart, MaidRepository maids,
                                   AddressService addresses, WalletService wallets) {
        return new HomeService(catalogue, cart, maids, addresses, wallets);
    }

    /** What the apps load first; the map settings come from {@code app.map.*}. */
    @Bean
    public BootstrapService bootstrapService(ContentSource content, CartService cart,
                                             @Value("${app.map.tile-url}") String tileUrl,
                                             @Value("${app.map.attribution}") String attribution,
                                             @Value("${app.map.user-agent}") String userAgent,
                                             @Value("${app.map.min-zoom:5}") int minZoom,
                                             @Value("${app.map.max-zoom:19}") int maxZoom,
                                             @Value("${app.map.default-zoom:17}") int defaultZoom,
                                             @Value("${app.map.fallback-lat:12.9716}") double fallbackLat,
                                             @Value("${app.map.fallback-lng:77.5946}") double fallbackLng) {
        return new BootstrapService(content, new BootstrapService.MapSettings(tileUrl, attribution, userAgent, minZoom,
                maxZoom, defaultZoom, new BootstrapService.Point(fallbackLat, fallbackLng)), cart.limits());
    }

    @Bean
    public AdminService adminService(AccountRepository accounts, MaidRepository maids, BookingRepository bookings,
                                     PaymentRepository payments, WalletService wallets, AccountService accountService,
                                     AuthService auth, CancellationService cancellations,
                                     AvailabilityService availability, MaidLockManager locks, AuditTrail audit,
                                     CityService cities, Clock clock,
                                     @Value("${booking.market-zone:Asia/Kolkata}") String marketZone) {
        return new AdminService(accounts, maids, bookings, payments, wallets, accountService, auth, cancellations,
                availability, locks, audit, cities, clock, ZoneId.of(marketZone));
    }
}
