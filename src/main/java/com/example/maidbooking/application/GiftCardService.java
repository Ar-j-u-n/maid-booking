package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.GiftCardRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentDetails;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.relationship.GiftCard;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.RateLimitedException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import com.example.maidbooking.domain.wallet.Wallet;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gift cards: a customer buys one (simulated UPI or card), gets a code to give, and whoever signs in with it adds the
 * amount to their Money as cash, once.
 *
 * <p>The code is a bearer secret, 12 characters from 32 (60 bits), shown only to the buyer, never written to the
 * audit log, and looked up by its SHA-256. Wrong codes are limited per account ({@link RelationshipPolicy}), so codes
 * can't be guessed by trying. Using one is a conditional update, so two people can never both use it.
 */
public final class GiftCardService {

    /** What is on sale. */
    public record Terms(List<Integer> amounts, int validityDays) {
    }

    /** A card the customer bought, with its code. {@code state}: UNUSED, USED or EXPIRED. */
    public record CardView(String id, String code, int amount, Instant purchasedAt, Instant expiresAt, String state,
                           Instant redeemedAt) {
    }

    public record Mine(Terms terms, List<CardView> cards) {
    }

    /** What admins see: never the code, only its last four characters. */
    public record AdminCard(String id, String lastFour, int amount, String buyerId, String buyerName,
                            Instant purchasedAt, Instant expiresAt, String state, String redeemedBy,
                            String redeemedByName, Instant redeemedAt) {
    }

    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 12;

    private final GiftCardRepository cards;
    private final WalletLedger ledger;
    private final AccountRepository accounts;
    private final PaymentMethodStrategies methods;
    private final PaymentGateway external;
    private final IdempotencyStore<String> idempotency;
    private final AuditTrail audit;
    private final Clock clock;
    private final RelationshipPolicy policy;
    private final SecureRandom random = new SecureRandom();
    /** Wrong codes per account, within the window. Per server instance. */
    private final ConcurrentHashMap<String, Deque<Instant>> misses = new ConcurrentHashMap<>();

    public GiftCardService(GiftCardRepository cards, WalletLedger ledger, AccountRepository accounts,
                           PaymentMethodStrategies methods, PaymentGateway external,
                           IdempotencyStore<String> idempotency, AuditTrail audit, Clock clock,
                           RelationshipPolicy policy) {
        this.cards = cards;
        this.ledger = ledger;
        this.accounts = accounts;
        this.methods = methods;
        this.external = external;
        this.idempotency = idempotency;
        this.audit = audit;
        this.clock = clock;
        this.policy = policy;
    }

    public Terms terms() {
        return new Terms(policy.giftCardAmounts(), policy.giftCardDays());
    }

    public Mine mine(Principal me) {
        requireCustomer(me);
        Instant now = clock.instant();
        return new Mine(terms(), cards.findByBuyer(me.accountId()).stream().map(c -> view(c, now)).toList());
    }

    /**
     * Buys a card for {@code amount} rupees with UPI or a card. Once per key: a repeat returns the same card without
     * charging again. 409 PAYMENT_DECLINED frees the key.
     */
    public Idempotent<CardView> buy(Principal me, int amount, PaymentMethod method, Map<String, String> details,
                                    IdempotencyKey key) {
        requireCustomer(me);
        if (method != PaymentMethod.UPI && method != PaymentMethod.CARD) {
            throw ValidationException.field("method", Words.say("giftCard.payGiftCardWith"));
        }
        if (!policy.giftCardAmounts().contains(amount)) {
            throw ValidationException.field("amount", Words.say("giftCard.pickOneAmountsShown"));
        }
        String fingerprint = "gift-card|" + me.accountId() + "|" + amount + "|" + method + "|"
                + new TreeMap<>(new PaymentDetails(details).values());
        Idempotent<String> outcome = Idempotent.run(idempotency, key, fingerprint, "gift card", () -> {
            BigDecimal price = BigDecimal.valueOf(amount).setScale(2);
            ChargeRequest charge = methods.forMethod(method).prepareCharge(new PaymentDetails(details), price, key);
            PaymentGateway.Response response = external.charge(charge);
            if (!response.approved()) {
                throw new ConflictException(Words.say("payment.declined", "reason", response.declineReason()),
                        "PAYMENT_DECLINED");
            }
            Instant now = clock.instant();
            String code = newCode();
            GiftCard card = cards.save(new GiftCard(UUID.randomUUID().toString(), code, hash(code), me.accountId(),
                    price, now, now.plus(Duration.ofDays(policy.giftCardDays())), method.name(),
                    response.reference(), null, null));
            audit.record(me, "GIFT_CARD_BOUGHT", "gift-card", card.id(),
                    Map.of("amount", String.valueOf(amount), "method", method.name()));
            return card.id();
        });
        GiftCard card = cards.findByBuyer(me.accountId()).stream()
                .filter(c -> c.id().equals(outcome.value())).findFirst().orElseThrow();
        return new Idempotent<>(view(card, clock.instant()), outcome.replayed());
    }

    /**
     * Adds a card to the customer's Money as cash. 400 for a code we don't know (counted: too many and it is 429);
     * 409 GIFT_CARD_USED or GIFT_CARD_EXPIRED.
     */
    public Wallet redeem(Principal me, String rawCode) {
        requireCustomer(me);
        Instant now = clock.instant();
        Duration window = Duration.ofMinutes(policy.redeemWindowMinutes());
        Deque<Instant> mine = misses.computeIfAbsent(me.accountId(), k -> new ArrayDeque<>());
        synchronized (mine) {
            while (!mine.isEmpty() && !mine.peekFirst().isAfter(now.minus(window))) {
                mine.pollFirst();
            }
            if (mine.size() >= policy.redeemAttempts()) {
                Duration wait = Duration.between(now, mine.peekFirst().plus(window));
                throw new RateLimitedException(Words.say("giftCard.tooManyTries",
                        "minutes", Math.max(1, wait.toMinutes())), wait);
            }
        }
        String code = normalise(rawCode);
        GiftCard card = code.length() != CODE_LENGTH ? null : cards.findByCodeHash(hash(code)).orElse(null);
        if (card == null) {
            synchronized (mine) {
                mine.addLast(now);
            }
            throw ValidationException.field("code", Words.say("giftCard.weDonKnowThis"));
        }
        switch (card.stateAt(now)) {
            case USED -> throw new ConflictException(Words.say("giftCard.thisGiftCardHas"), "GIFT_CARD_USED");
            case EXPIRED -> throw new ConflictException(Words.say("giftCard.thisGiftCardHas2"), "GIFT_CARD_EXPIRED");
            case UNUSED -> { }
        }
        if (!cards.markRedeemed(card.id(), me.accountId(), now)) {
            throw new ConflictException(Words.say("giftCard.thisGiftCardHas"), "GIFT_CARD_USED");
        }
        ledger.record(me.accountId(), List.of(LedgerEntry.credit(me.accountId(), Bucket.CASH, EntryType.GIFT_CARD,
                card.amount(), "giftcard:" + card.id(), Words.say("giftCard.giftCard"), now, null)));
        audit.record(me, "GIFT_CARD_REDEEMED", "gift-card", card.id(),
                Map.of("amount", card.amount().toBigInteger().toString()));
        return ledger.wallet(me.accountId());
    }

    public List<AdminCard> all(Principal admin) {
        if (admin == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        admin.require(Role.ADMIN);
        Instant now = clock.instant();
        return cards.findAll().stream()
                .map(c -> new AdminCard(c.id(), c.lastFour(), c.amount().intValue(), c.buyerId(), name(c.buyerId()),
                        c.purchasedAt(), c.expiresAt(), c.stateAt(now).name(), c.redeemedBy(),
                        c.redeemedBy() == null ? null : name(c.redeemedBy()), c.redeemedAt()))
                .toList();
    }

    private CardView view(GiftCard card, Instant now) {
        return new CardView(card.id(), card.code(), card.amount().intValue(), card.purchasedAt(), card.expiresAt(),
                card.stateAt(now).name(), card.redeemedAt());
    }

    private String name(String accountId) {
        return accounts.findById(accountId).map(Account::name).filter(n -> n != null && !n.isBlank())
                .orElse(null);
    }

    /** XXXX-XXXX-XXXX from 32 letters and digits that can't be mistaken for each other. */
    private String newCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) {
            if (i > 0 && i % 4 == 0) {
                code.append('-');
            }
            code.append(LETTERS.charAt(random.nextInt(LETTERS.length())));
        }
        return code.toString();
    }

    /** As typed, in any case, with or without dashes and spaces. */
    static String normalise(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    static String hash(String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalise(code).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void requireCustomer(Principal me) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.CUSTOMER);
    }
}
