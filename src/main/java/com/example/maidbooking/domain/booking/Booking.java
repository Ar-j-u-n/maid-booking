package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * A customer's booking of one maid. Instant and scheduled bookings have one occurrence; recurring bookings
 * have one per repetition. Immutable: every change returns a new Booking, which the repository stores
 * in place of the old one.
 *
 * <p>Holds: a one-off booking holds its slot unpaid only until {@code holdExpiresAt}. After that the slot
 * is free for others at once ({@link #activeSlots(Instant)} reads the time), and
 * {@link #expireLapsedHolds(Instant)} shows the unpaid occurrences as EXPIRED. Recurring bookings are paid
 * visit by visit, so they have no hold limit ({@code holdExpiresAt} is null).
 *
 * <p>The professional accepts or declines a paid booking ({@link PartnerDecision}); new bookings are PENDING.
 * The customer gets a 4-digit {@code startCode} and reads it out at the door: the professional needs it to
 * start a visit.
 *
 * @param customer        optional: who the visit is for and where
 * @param partnerDecision the professional's answer (PENDING if null)
 * @param startCode       4 digits, "0000" to "9999"; generated if null
 * @param ruleVersion     the rule set it was sold under (prices, refunds, commission); 0 for a booking made
 *                        before rule sets existed, which reads as version 1
 * @param tasks           what a cart booking is for (catalogue services and minutes); empty for a booking of one
 *                        service, which {@code service} names. A cart booking's {@code service} is the skill of its
 *                        first task.
 * @param dispatch        who was asked to do it and who passed it on ({@link Dispatch#NONE} if null)
 */
public record Booking(
        String id,
        String maidId,
        String customerId,
        BookingType type,
        Skill service,
        Instant createdAt,
        Instant holdExpiresAt,
        CustomerDetails customer,
        List<BookingOccurrence> occurrences,
        PartnerDecision partnerDecision,
        String startCode,
        int ruleVersion,
        List<BookingTask> tasks,
        Dispatch dispatch) {

    private static final SecureRandom RANDOM = new SecureRandom();

    public Booking {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(maidId, "maidId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(createdAt, "createdAt");
        if (occurrences == null || occurrences.isEmpty()) {
            throw new ValidationException("A booking needs at least one occurrence");
        }
        occurrences = occurrences.stream()
                .sorted(Comparator.comparing((BookingOccurrence o) -> o.slot().start()))
                .toList();
        partnerDecision = partnerDecision == null ? PartnerDecision.PENDING : partnerDecision;
        startCode = startCode == null ? newStartCode() : startCode;
        if (!startCode.matches("[0-9]{4}")) {
            throw new ValidationException("startCode must be 4 digits");
        }
        if (ruleVersion < 0) {
            throw new ValidationException("ruleVersion can't be negative");
        }
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
        dispatch = dispatch == null ? Dispatch.NONE : dispatch;
    }

    public Booking(String id, String maidId, String customerId, BookingType type, Skill service, Instant createdAt,
                   Instant holdExpiresAt, CustomerDetails customer, List<BookingOccurrence> occurrences,
                   PartnerDecision partnerDecision, String startCode, int ruleVersion, List<BookingTask> tasks) {
        this(id, maidId, customerId, type, service, createdAt, holdExpiresAt, customer, occurrences, partnerDecision,
                startCode, ruleVersion, tasks, Dispatch.NONE);
    }

    public Booking(String id, String maidId, String customerId, BookingType type, Skill service, Instant createdAt,
                   Instant holdExpiresAt, CustomerDetails customer, List<BookingOccurrence> occurrences,
                   PartnerDecision partnerDecision, String startCode, int ruleVersion) {
        this(id, maidId, customerId, type, service, createdAt, holdExpiresAt, customer, occurrences, partnerDecision,
                startCode, ruleVersion, List.of());
    }

    public Booking(String id, String maidId, String customerId, BookingType type, Skill service, Instant createdAt,
                   Instant holdExpiresAt, CustomerDetails customer, List<BookingOccurrence> occurrences,
                   PartnerDecision partnerDecision, String startCode) {
        this(id, maidId, customerId, type, service, createdAt, holdExpiresAt, customer, occurrences, partnerDecision,
                startCode, 0);
    }

    /** A PENDING booking with a fresh start code. */
    public Booking(String id, String maidId, String customerId, BookingType type, Skill service, Instant createdAt,
                   Instant holdExpiresAt, CustomerDetails customer, List<BookingOccurrence> occurrences) {
        this(id, maidId, customerId, type, service, createdAt, holdExpiresAt, customer, occurrences,
                PartnerDecision.PENDING, null);
    }

    private static String newStartCode() {
        return String.format("%04d", RANDOM.nextInt(10_000));
    }

    /** A booking with no hold limit and no customer details. */
    public static Booking create(String maidId, String customerId, BookingType type, Skill service,
                                 List<TimeSlot> slots, Pricing pricing, Instant now) {
        return create(maidId, customerId, type, service, slots, pricing, now, null, null);
    }

    public static Booking create(String maidId, String customerId, BookingType type, Skill service,
                                 List<TimeSlot> slots, Pricing pricing, Instant now,
                                 Instant holdExpiresAt, CustomerDetails customer) {
        List<BookingOccurrence> occurrences = slots.stream()
                .map(slot -> BookingOccurrence.pending(slot, pricing.priceFor(service, slot)))
                .toList();
        return new Booking(UUID.randomUUID().toString(), maidId, customerId, type, service, now, holdExpiresAt,
                customer, occurrences, PartnerDecision.PENDING, newStartCode());
    }

    /**
     * A booking priced by {@code rules}: each visit costs the professional's rate for its length, plus any
     * busy-time surcharge, plus {@code tip} per visit.
     */
    public static Booking create(String maidId, String customerId, BookingType type, Skill service,
                                 List<TimeSlot> slots, Maid maid, RuleSet rules, BigDecimal tip, Instant now,
                                 Instant holdExpiresAt, CustomerDetails customer) {
        List<BookingOccurrence> occurrences = slots.stream()
                .map(slot -> {
                    var price = rules.pricing().price(maid.pricing(), service, slot, maid.zone(), tip);
                    return BookingOccurrence.pending(slot, price.total(), price.surcharge(), price.tip());
                })
                .toList();
        return new Booking(UUID.randomUUID().toString(), maidId, customerId, type, service, now, holdExpiresAt,
                customer, occurrences, PartnerDecision.PENDING, newStartCode(), rules.version());
    }

    /**
     * A cart booking: one visit in {@code slot} for several tasks, at a price worked out from the catalogue
     * ({@code total} includes the fee, GST, any busy-time {@code surcharge} and the {@code tip}).
     */
    public static Booking forCart(String maidId, String customerId, BookingType type, Skill service, TimeSlot slot,
                                  BigDecimal total, BigDecimal surcharge, BigDecimal tip, List<BookingTask> tasks,
                                  int ruleVersion, Instant now, Instant holdExpiresAt, CustomerDetails customer) {
        return forCart(maidId, customerId, type, service, slot, total, surcharge, tip, null, tasks, ruleVersion, now,
                holdExpiresAt, customer);
    }

    /** As above, with a {@code boost} (in {@code total}) that the professional keeps in full. */
    public static Booking forCart(String maidId, String customerId, BookingType type, Skill service, TimeSlot slot,
                                  BigDecimal total, BigDecimal surcharge, BigDecimal tip, BigDecimal boost,
                                  List<BookingTask> tasks, int ruleVersion, Instant now, Instant holdExpiresAt,
                                  CustomerDetails customer) {
        return forCart(maidId, customerId, type, service, List.of(BookingOccurrence.pending(slot, total, surcharge,
                tip, boost)), tasks, ruleVersion, now, holdExpiresAt, customer);
    }

    /**
     * A cart booking of one or more unpaid {@code visits}, each priced already (a repeat booking has one visit a
     * week, all for the same tasks).
     */
    public static Booking forCart(String maidId, String customerId, BookingType type, Skill service,
                                  List<BookingOccurrence> visits, List<BookingTask> tasks, int ruleVersion,
                                  Instant now, Instant holdExpiresAt, CustomerDetails customer) {
        if (tasks == null || tasks.isEmpty()) {
            throw new ValidationException("A cart booking needs at least one task");
        }
        return new Booking(UUID.randomUUID().toString(), maidId, customerId, type, service, now, holdExpiresAt,
                customer, visits, PartnerDecision.PENDING, newStartCode(), ruleVersion, tasks);
    }

    /** Whether the customer paid a boost, so professionals outside their usual hours may take it. */
    public boolean isBoosted() {
        return occurrences.stream().anyMatch(BookingOccurrence::isBoosted);
    }

    /** Every skill the visit needs: each task's, or the booked service for a booking without tasks. */
    public Set<Skill> requiredSkills() {
        java.util.EnumSet<Skill> skills = java.util.EnumSet.of(service);
        tasks.stream().map(BookingTask::skill).filter(Objects::nonNull).forEach(skills::add);
        return java.util.Collections.unmodifiableSet(skills);
    }

    /** The rule version to apply to this booking (version 1 for bookings older than rule sets). */
    public int effectiveRuleVersion() {
        return ruleVersion == 0 ? 1 : ruleVersion;
    }

    public BookingStatus status() {
        if (occurrences.stream().noneMatch(BookingOccurrence::isActive)) {
            boolean allExpired = occurrences.stream().allMatch(o -> o.status() == OccurrenceStatus.EXPIRED);
            return allExpired ? BookingStatus.EXPIRED : BookingStatus.CANCELLED;
        }
        boolean unpaid = occurrences.stream().anyMatch(o -> o.status() == OccurrenceStatus.PENDING_PAYMENT);
        return unpaid ? BookingStatus.PENDING_PAYMENT : BookingStatus.CONFIRMED;
    }

    /** True once the unpaid hold has run out (never for a booking without a hold limit). */
    public boolean holdLapsed(Instant now) {
        return holdExpiresAt != null && !now.isBefore(holdExpiresAt);
    }

    /** This booking as it stands at {@code now}: unpaid occurrences become EXPIRED once the hold has lapsed. */
    public Booking expireLapsedHolds(Instant now) {
        if (!holdLapsed(now) || occurrences.stream().noneMatch(o -> o.status() == OccurrenceStatus.PENDING_PAYMENT)) {
            return this;
        }
        return withOccurrences(occurrences.stream()
                .map(o -> o.status() == OccurrenceStatus.PENDING_PAYMENT ? o.expire() : o)
                .toList());
    }

    public BookingOccurrence occurrence(String occurrenceId) {
        return occurrences.stream()
                .filter(o -> o.id().equals(occurrenceId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Occurrence", occurrenceId));
    }

    /** The only occurrence; asks the caller to name one when there are several. */
    public BookingOccurrence soleOccurrence() {
        if (occurrences.size() != 1) {
            throw new ValidationException("Booking " + id + " has " + occurrences.size()
                    + " occurrences: give the occurrenceId");
        }
        return occurrences.get(0);
    }

    /** Slots of the live occurrences, by status alone. */
    public List<TimeSlot> activeSlots() {
        return occurrences.stream().filter(BookingOccurrence::isActive).map(BookingOccurrence::slot).toList();
    }

    /** Slots this booking blocks at {@code now}: a lapsed unpaid hold no longer blocks anything. */
    public List<TimeSlot> activeSlots(Instant now) {
        return expireLapsedHolds(now).activeSlots();
    }

    /** Sum of the prices of occurrences that are not cancelled. */
    public BigDecimal activeTotal() {
        return occurrences.stream()
                .filter(BookingOccurrence::isActive)
                .map(BookingOccurrence::price)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public Booking confirm(String occurrenceId) {
        return replace(occurrenceId, BookingOccurrence::confirm);
    }

    public Booking cancel(Collection<String> occurrenceIds) {
        Set<String> ids = Set.copyOf(occurrenceIds);
        ids.forEach(this::occurrence);
        List<BookingOccurrence> updated = occurrences.stream()
                .map(o -> ids.contains(o.id()) ? o.cancel() : o)
                .toList();
        return withOccurrences(updated);
    }

    /**
     * The professional takes the booking. Needs at least one paid visit (NOT_PAID); a declined or cancelled
     * booking can't be accepted (NOT_ACCEPTABLE). Accepting twice changes nothing.
     */
    public Booking accept() {
        if (partnerDecision == PartnerDecision.ACCEPTED) {
            return this;
        }
        if (partnerDecision == PartnerDecision.DECLINED || status() == BookingStatus.CANCELLED) {
            throw new InvalidStateTransitionException("Booking " + id + " is "
                    + (partnerDecision == PartnerDecision.DECLINED ? "declined" : "cancelled")
                    + " and can't be accepted", "NOT_ACCEPTABLE");
        }
        if (occurrences.stream().noneMatch(o -> o.status() == OccurrenceStatus.CONFIRMED)) {
            throw new InvalidStateTransitionException("Booking " + id + " has no paid visit yet", "NOT_PAID");
        }
        return withDecision(PartnerDecision.ACCEPTED);
    }

    /**
     * Live visits a decline would cancel: those that hold the slot and haven't started by {@code now}.
     */
    public List<BookingOccurrence> declinable(Instant now) {
        return occurrences.stream().filter(BookingOccurrence::isActive).filter(o -> !o.hasStartedBy(now)).toList();
    }

    /**
     * The professional turns the booking down: it becomes DECLINED and every {@link #declinable} visit is
     * cancelled. An accepted booking can't be declined (ALREADY_ACCEPTED). Declining twice changes nothing.
     */
    public Booking decline(Instant now) {
        if (partnerDecision == PartnerDecision.DECLINED) {
            return this;
        }
        if (partnerDecision == PartnerDecision.ACCEPTED) {
            throw new InvalidStateTransitionException("Booking " + id + " was already accepted", "ALREADY_ACCEPTED");
        }
        return withDecision(PartnerDecision.DECLINED)
                .cancel(declinable(now).stream().map(BookingOccurrence::id).toList());
    }

    /**
     * Nobody else could take the booking after its professional declined it or gave it up: it becomes DECLINED and
     * every {@link #declinable} visit is cancelled, whether or not it had been accepted. Repeating it changes nothing.
     */
    public Booking withdraw(Instant now) {
        if (partnerDecision == PartnerDecision.DECLINED) {
            return this;
        }
        return withDecision(PartnerDecision.DECLINED)
                .cancel(declinable(now).stream().map(BookingOccurrence::id).toList());
    }

    /**
     * Starts a visit with the customer's code. Needs an ACCEPTED booking (NOT_ACCEPTED) and a paid visit;
     * a wrong code is WRONG_START_CODE; then the time rules of {@link BookingOccurrence#start}, which let a
     * professional who has {@code arrived} start early. A visit already under way or done is returned unchanged.
     */
    public Booking startVisit(String occurrenceId, String code, Instant now, boolean arrived) {
        BookingOccurrence occurrence = occurrence(occurrenceId);
        if (partnerDecision != PartnerDecision.ACCEPTED) {
            throw new InvalidStateTransitionException("Booking " + id + " has not been accepted", "NOT_ACCEPTED");
        }
        if (occurrence.visitStarted()) {
            return this;
        }
        occurrence.requirePaid();
        if (code == null || !startCode.equals(code.trim())) {
            throw new ConflictException("That is not the customer's start code", "WRONG_START_CODE");
        }
        return replace(occurrenceId, o -> o.start(now, arrived));
    }

    /** Completes a visit under way (NOT_STARTED if it isn't); completing it again changes nothing. */
    public Booking completeVisit(String occurrenceId, Instant now) {
        BookingOccurrence occurrence = occurrence(occurrenceId);
        if (occurrence.visitStatus() == VisitStatus.COMPLETED) {
            return this;
        }
        return replace(occurrenceId, o -> o.complete(now));
    }

    /** One visit moved to {@code slot}, at {@code price}; see {@link BookingOccurrence#movedTo}. */
    public Booking moveVisit(String occurrenceId, TimeSlot slot, BigDecimal price, BigDecimal surcharge) {
        return replace(occurrenceId, o -> o.movedTo(slot, price, surcharge));
    }

    /** A visit under way made longer; see {@link BookingOccurrence#extendedBy}. */
    public Booking extendVisit(String occurrenceId, java.time.Duration extra, BigDecimal amount) {
        return replace(occurrenceId, o -> o.extendedBy(extra, amount));
    }

    private Booking replace(String occurrenceId, UnaryOperator<BookingOccurrence> change) {
        occurrence(occurrenceId);
        List<BookingOccurrence> updated = occurrences.stream()
                .map(o -> o.id().equals(occurrenceId) ? change.apply(o) : o)
                .toList();
        return withOccurrences(updated);
    }

    /**
     * The booking moves to another professional, who has to accept it afresh; the one who had it is remembered in
     * {@link Dispatch#passedOver} so it is never offered back to them automatically. Refused once a visit has started
     * (VISIT_STARTED) or when nothing is left to do (NOTHING_TO_REASSIGN). Same professional: no change.
     */
    public Booking reassignTo(String newMaidId, Instant now) {
        Objects.requireNonNull(newMaidId, "newMaidId");
        if (newMaidId.equals(maidId)) {
            return this;
        }
        if (occurrences.stream().anyMatch(o -> o.isActive() && o.visitStarted())) {
            throw new InvalidStateTransitionException("A visit of booking " + id + " has started", "VISIT_STARTED");
        }
        if (occurrences.stream().noneMatch(o -> o.isActive() && !o.hasStartedBy(now))) {
            throw new InvalidStateTransitionException("Booking " + id + " has no visit still to come",
                    "NOTHING_TO_REASSIGN");
        }
        return new Booking(id, newMaidId, customerId, type, service, createdAt, holdExpiresAt, customer, occurrences,
                PartnerDecision.PENDING, startCode, ruleVersion, tasks, dispatch.passOver(maidId, now));
    }

    /** For account deletion: drops the customer's name, number and address; the booking itself stays. */
    public Booking withoutCustomerDetails() {
        return customer == null ? this : new Booking(id, maidId, customerId, type, service, createdAt, holdExpiresAt,
                null, occurrences, partnerDecision, startCode, ruleVersion, tasks, dispatch);
    }

    /** A paid visit still to come (not finished, not cancelled): blocks deleting either side's account. */
    public long upcomingPaidVisits(Instant now) {
        return occurrences.stream()
                .filter(o -> o.status() == OccurrenceStatus.CONFIRMED)
                .filter(o -> o.visitStatus() != VisitStatus.COMPLETED)
                .filter(o -> !o.hasEndedBy(now))
                .count();
    }

    private Booking withOccurrences(List<BookingOccurrence> updated) {
        return new Booking(id, maidId, customerId, type, service, createdAt, holdExpiresAt, customer, updated,
                partnerDecision, startCode, ruleVersion, tasks, dispatch);
    }

    private Booking withDecision(PartnerDecision decision) {
        return new Booking(id, maidId, customerId, type, service, createdAt, holdExpiresAt, customer, occurrences,
                decision, startCode, ruleVersion, tasks, dispatch);
    }
}
