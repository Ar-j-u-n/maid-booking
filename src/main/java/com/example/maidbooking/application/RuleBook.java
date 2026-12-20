package com.example.maidbooking.application;

import com.example.maidbooking.application.port.RuleSetRepository;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.rules.CancellationRules;
import com.example.maidbooking.domain.rules.PartnerRules;
import com.example.maidbooking.domain.rules.PassRules;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.rules.SlotRules;
import com.example.maidbooking.domain.rules.WalletRules;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * The business rules in force: which {@link RuleSet} version applies now, and which applied to a booking.
 * Admins publish new versions; each takes effect at its {@code effectiveFrom} and is never edited. The first
 * time the store is empty, version 1 is saved from {@code starting}.
 */
public final class RuleBook {

    /** How far in the past a new version's start may be, to allow for clock skew. */
    private static final Duration GRACE = Duration.ofMinutes(1);

    private final RuleSetRepository repository;
    private final Clock clock;
    private final Supplier<RuleSet> starting;
    private final AuditTrail audit;
    /** Versions are never edited, so the list is kept until this instance publishes a new one. */
    private volatile List<RuleSet> cached;

    public RuleBook(RuleSetRepository repository, Clock clock, Supplier<RuleSet> starting, AuditTrail audit) {
        this.repository = repository;
        this.clock = clock;
        this.starting = starting;
        this.audit = audit;
    }

    /** The version in force now: the newest whose {@code effectiveFrom} has come. */
    public RuleSet current() {
        Instant now = clock.instant();
        return history().stream()
                .filter(rules -> !rules.effectiveFrom().isAfter(now))
                .max(Comparator.comparingInt(RuleSet::version))
                .orElseThrow(() -> new IllegalStateException("No rule set is in force"));
    }

    /** The version a booking was sold under (version 1 for bookings older than rule sets). */
    public RuleSet forBooking(Booking booking) {
        return version(booking.effectiveRuleVersion());
    }

    public RuleSet version(int version) {
        return history().stream().filter(rules -> rules.version() == version).findFirst()
                .orElseThrow(() -> new NotFoundException("Rule set", "v" + version));
    }

    /** Every version, newest first, including any not yet in force. */
    public List<RuleSet> history() {
        List<RuleSet> versions = cached;
        if (versions == null) {
            seedIfEmpty();
            versions = repository.findAll().stream().sorted(Comparator.comparingInt(RuleSet::version).reversed()).toList();
            cached = versions;
        }
        return versions;
    }

    /**
     * A new version to publish.
     *
     * @param baseVersion   the newest version the admin started from; if someone has published since, the draft
     *                      is refused, so a second editor can't quietly undo the first one's change. Null skips the
     *                      check (scripts that publish a whole rule set)
     * @param effectiveFrom when it takes effect; null means now. It can't be in the past: what is sold stays sold
     * @param wallet        null keeps the wallet rules of the version in force
     * @param pass          null keeps the Pass of the version in force
     */
    public record Draft(Integer baseVersion, Instant effectiveFrom, String note, PricingRules pricing,
                        SlotRules slots, CancellationRules cancellation, PartnerRules partner, WalletRules wallet,
                        PassRules pass) {

        public Draft(Integer baseVersion, Instant effectiveFrom, String note, PricingRules pricing, SlotRules slots,
                     CancellationRules cancellation, PartnerRules partner, WalletRules wallet) {
            this(baseVersion, effectiveFrom, note, pricing, slots, cancellation, partner, wallet, null);
        }
    }

    /** Publishes a version with no base-version check, taking effect at {@code effectiveFrom} (now if null). */
    public RuleSet publish(Principal admin, Instant effectiveFrom, String note, PricingRules pricing,
                           SlotRules slots, CancellationRules cancellation, PartnerRules partner) {
        return publish(admin, new Draft(null, effectiveFrom, note, pricing, slots, cancellation, partner, null));
    }

    public synchronized RuleSet publish(Principal admin, Draft draft) {
        admin.require(Role.ADMIN);
        Instant now = clock.instant();
        Instant from = draft.effectiveFrom() == null ? now : draft.effectiveFrom();
        if (from.isBefore(now.minus(GRACE))) {
            throw new ValidationException("effectiveFrom can't be in the past");
        }
        int newest = history().get(0).version();
        if (draft.baseVersion() != null && draft.baseVersion() != newest) {
            throw new ConflictException("Version " + newest + " was published after you started. Reload to see it, "
                    + "then make your change again", "RULES_CHANGED");
        }
        int next = newest + 1;
        RuleSet rules = new RuleSet(next, from, now, admin.accountId(), draft.note(), draft.pricing(), draft.slots(),
                draft.cancellation(), draft.partner(), draft.wallet() == null ? current().wallet() : draft.wallet(),
                draft.pass() == null ? current().pass() : draft.pass());
        boolean saved = repository.insert(rules);
        cached = null;
        if (!saved) {
            throw new ConflictException("Version " + next + " was just published by someone else: try again",
                    "RULES_CHANGED");
        }
        audit.record(admin, "RULES_PUBLISHED", "rules", "v" + next,
                Map.of("effectiveFrom", from.toString(), "note", rules.note()));
        return rules;
    }

    private synchronized void seedIfEmpty() {
        if (repository.findByVersion(1).isEmpty()) {
            repository.insert(starting.get());
        }
    }
}
