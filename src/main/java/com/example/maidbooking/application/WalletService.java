package com.example.maidbooking.application;

import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.IdempotencyStore;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.ReferralRepository;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.OccurrenceStatus;
import com.example.maidbooking.domain.booking.VisitStatus;
import com.example.maidbooking.domain.payment.ChargeRequest;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.payment.PaymentDetails;
import com.example.maidbooking.domain.payment.PaymentMethod;
import com.example.maidbooking.domain.payment.PaymentMethodStrategies;
import com.example.maidbooking.domain.rules.WalletRules;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import com.example.maidbooking.domain.wallet.Referral;
import com.example.maidbooking.domain.wallet.Wallet;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The customer's balance: reading it, topping it up (simulated UPI or card), referral codes and rewards, and
 * admin corrections. Paying from the balance and refunds into it go through {@link WalletLedger}.
 */
public final class WalletService {

    /** A customer's referral page. {@code code} is null until they have had a paid visit ({@code unlocked}). */
    public record ReferralStatus(String code, boolean unlocked, int referrerReward, int refereeReward,
                                 int friendsJoined, int friendsRewarded, BigDecimal earned, String joinedWith,
                                 boolean canUseCode) {
    }

    private static final String CODE_LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final WalletLedger ledger;
    private final ReferralRepository referrals;
    private final BookingRepository bookings;
    private final PaymentMethodStrategies methods;
    private final PaymentGateway external;
    private final IdempotencyStore<String> idempotency;
    private final AuditTrail audit;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public WalletService(WalletLedger ledger, ReferralRepository referrals, BookingRepository bookings,
                         PaymentMethodStrategies methods, PaymentGateway external, IdempotencyStore<String> idempotency,
                         AuditTrail audit, Clock clock) {
        this.ledger = ledger;
        this.referrals = referrals;
        this.bookings = bookings;
        this.methods = methods;
        this.external = external;
        this.idempotency = idempotency;
        this.audit = audit;
        this.clock = clock;
    }

    public Wallet wallet(String accountId) {
        return ledger.wallet(accountId);
    }

    public WalletRules rules() {
        return ledger.walletRules();
    }

    /**
     * Adds {@code amount} with UPI or a card (simulated), plus the rules' bonus. Once per key: a repeat returns
     * the balance without charging again. A declined charge is a 409 PAYMENT_DECLINED and frees the key.
     */
    public Idempotent<Wallet> topUp(String accountId, BigDecimal amount, PaymentMethod method,
                                    Map<String, String> details, IdempotencyKey key) {
        if (method == PaymentMethod.BALANCE) {
            throw ValidationException.field("method", Words.say("money.topUpWithUpi"));
        }
        WalletRules rules = rules();
        BigDecimal topUp = rules.checkTopUp(amount);
        String fingerprint = Fingerprint.of("top-up", accountId, topUp, method, new PaymentDetails(details).values());
        Idempotent<String> outcome = Idempotent.run(idempotency, key, fingerprint, "top-up", () -> {
            ChargeRequest charge = methods.forMethod(method).prepareCharge(new PaymentDetails(details), topUp, key);
            PaymentGateway.Response response = external.charge(charge);
            if (!response.approved()) {
                throw new ConflictException(Words.say("money.topUp.declined", "reason", response.declineReason()),
                        "PAYMENT_DECLINED");
            }
            Instant now = clock.instant();
            List<LedgerEntry> moves = new ArrayList<>();
            moves.add(LedgerEntry.credit(accountId, Bucket.CASH, EntryType.TOP_UP, topUp, "topup:" + key.value(),
                    Words.say("money.entry.topUp", "method", label(method)), now, null));
            BigDecimal bonus = rules.bonusFor(topUp);
            if (bonus.signum() > 0) {
                moves.add(LedgerEntry.credit(accountId, Bucket.BONUS, EntryType.TOP_UP_BONUS, bonus,
                        "topup-bonus:" + key.value(), Words.say("money.entry.topUpBonus",
                                "percent", rules.topUpBonusPercent(), "amount", topUp.toBigInteger()),
                        now, now.plus(Duration.ofDays(rules.bonusExpiryDays()))));
            }
            ledger.record(accountId, moves);
            return "topup:" + key.value();
        });
        return new Idempotent<>(wallet(accountId), outcome.replayed());
    }

    // ---------- Referrals ----------

    public ReferralStatus referral(String accountId) {
        WalletRules rules = rules();
        boolean unlocked = hasPaidVisit(accountId);
        String code = unlocked ? codeFor(accountId) : referrals.codeOf(accountId).orElse(null);
        List<Referral> friends = referrals.findByReferrer(accountId);
        int rewarded = (int) friends.stream().filter(f -> f.rewardedAt() != null).count();
        BigDecimal earned = friends.stream()
                .map(f -> ledger.entry(accountId, "referral:" + f.refereeId()).map(LedgerEntry::amount)
                        .orElse(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        String joinedWith = referrals.findByReferee(accountId).map(Referral::code).orElse(null);
        return new ReferralStatus(code, unlocked, rules.referrerReward(), rules.refereeReward(), friends.size(),
                rewarded, earned, joinedWith, joinedWith == null && !hasPaidVisit(accountId));
    }

    /**
     * A new customer uses a friend's code: they get the welcome bonus now, the friend gets theirs after the new
     * customer's first visit is completed. Only before one's own first paid visit, once, and never one's own code.
     */
    public Wallet useReferralCode(String accountId, String rawCode) {
        String code = rawCode == null ? "" : rawCode.strip().toUpperCase(Locale.ROOT);
        String owner = referrals.ownerOfCode(code)
                .orElseThrow(() -> new ValidationException(code.isEmpty()
                        ? Words.say("money.referral.none") : Words.say("money.referral.unknown", "code", code)));
        if (owner.equals(accountId)) {
            throw new ValidationException(Words.say("money.youCanUseYour"));
        }
        if (referrals.findByReferee(accountId).isPresent()) {
            throw new ConflictException(Words.say("money.youHaveAlreadyUsed"), "ALREADY_REFERRED");
        }
        if (hasPaidVisit(accountId)) {
            throw new ConflictException(Words.say("money.referralCodesAreNew"),
                    "NOT_NEW_CUSTOMER");
        }
        Instant now = clock.instant();
        if (!referrals.insert(new Referral(code, owner, accountId, now, null))) {
            throw new ConflictException(Words.say("money.youHaveAlreadyUsed"), "ALREADY_REFERRED");
        }
        WalletRules rules = rules();
        if (rules.refereeReward() > 0) {
            ledger.record(accountId, List.of(LedgerEntry.credit(accountId, Bucket.BONUS, EntryType.WELCOME_REWARD,
                    BigDecimal.valueOf(rules.refereeReward()), "welcome:" + accountId,
                    Words.say("money.entry.welcome", "code", code), now,
                    now.plus(Duration.ofDays(rules.referralExpiryDays())))));
        }
        return wallet(accountId);
    }

    /** After a completed visit: the first one of a referred customer pays their friend's reward, once. */
    public void visitCompleted(Booking booking) {
        boolean completed = booking.occurrences().stream().anyMatch(o -> o.visitStatus() == VisitStatus.COMPLETED);
        if (!completed) {
            return;
        }
        referrals.findByReferee(booking.customerId()).filter(r -> r.rewardedAt() == null).ifPresent(referral -> {
            WalletRules rules = rules();
            Instant now = clock.instant();
            if (rules.referrerReward() > 0) {
                ledger.record(referral.referrerId(), List.of(LedgerEntry.credit(referral.referrerId(), Bucket.BONUS,
                        EntryType.REFERRAL_REWARD, BigDecimal.valueOf(rules.referrerReward()),
                        "referral:" + referral.refereeId(), Words.say("money.yourFriendFinishedTheir"), now,
                        now.plus(Duration.ofDays(rules.referralExpiryDays())))));
            }
            referrals.update(referral.rewarded(now));
        });
    }

    // ---------- Admin ----------

    /** An admin's correction: positive adds, negative takes away (never below zero). Audited with its note. */
    public Wallet adjust(Principal admin, String accountId, Bucket bucket, BigDecimal amount, String note) {
        admin.require(Role.ADMIN);
        if (bucket == null || amount == null || amount.signum() == 0 || amount.scale() > 2) {
            throw new ValidationException("An adjustment needs a bucket and an amount other than zero, to the paisa");
        }
        String why = note == null ? "" : note.strip();
        if (why.length() < 3 || why.length() > 200) {
            throw new ValidationException("Say why, in 3 to 200 characters");
        }
        Instant now = clock.instant();
        String reference = "adjust:" + UUID.randomUUID();
        LedgerEntry entry = amount.signum() > 0
                ? LedgerEntry.credit(accountId, bucket, EntryType.ADJUSTMENT, amount, reference, why, now,
                        bucket == Bucket.BONUS ? now.plus(Duration.ofDays(rules().bonusExpiryDays())) : null)
                : LedgerEntry.debit(accountId, bucket, EntryType.ADJUSTMENT, amount, reference, why, now);
        ledger.record(accountId, List.of(entry));
        audit.record(admin, "WALLET_ADJUSTED", "account", accountId, Map.of(
                "bucket", bucket.name(), "amount", amount.setScale(2, RoundingMode.HALF_UP).toPlainString(), "note", why));
        return wallet(accountId);
    }

    // ---------- Internals ----------

    private boolean hasPaidVisit(String accountId) {
        return bookings.findAll().stream()
                .filter(b -> accountId.equals(b.customerId()))
                .flatMap(b -> b.occurrences().stream())
                .anyMatch(o -> o.status() == OccurrenceStatus.CONFIRMED);
    }

    /** The account's code, made on first use: six letters and digits that can't be confused (no 0/O, 1/I). */
    private String codeFor(String accountId) {
        for (int attempt = 0; attempt < 8; attempt++) {
            var existing = referrals.codeOf(accountId);
            if (existing.isPresent()) {
                return existing.get();
            }
            StringBuilder code = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                code.append(CODE_LETTERS.charAt(random.nextInt(CODE_LETTERS.length())));
            }
            referrals.saveCode(accountId, code.toString());
        }
        return referrals.codeOf(accountId).orElseThrow(() -> new IllegalStateException("No free referral code"));
    }

    private static String label(PaymentMethod method) {
        return switch (method) {
            case UPI -> "UPI";
            case CARD -> "card";
            case WALLET -> "e-wallet";
            case BALANCE -> "balance";
        };
    }
}
