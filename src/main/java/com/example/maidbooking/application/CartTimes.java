package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.rules.SlotRules;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * When a cart can happen: Instant, and the times on offer, and who can take a visit at a time.
 *
 * <ul>
 *   <li>The visit lasts the tasks' minutes added up, rounded up to 30.</li>
 *   <li>Instant starts when the professional gets there: now (rounded up to 5 minutes) plus the arrival window,
 *       inside service hours (the slot rules' first start to last end, market time). The professional must be
 *       free from now until the visit ends.</li>
 *   <li>Times on offer are the slot grid's, listed only when at least one professional in the city with every
 *       skill the tasks need is free for the whole visit.</li>
 * </ul>
 */
final class CartTimes {

    /**
     * Who can take a visit at some time: someone working then (FREE), only someone open to boosts outside their
     * hours (BOOSTED: the customer pays the boost), or nobody (NONE). Nobody's other bookings are ever moved.
     */
    enum Reach { FREE, BOOSTED, NONE }

    /**
     * @param inHours       whether an instant visit fits in service hours now
     * @param closedCaption why not, e.g. "Back at 7 am"
     * @param slot          the visit: from when the professional gets there
     * @param mustBeFree    from now until the visit ends
     */
    record InstantPlan(boolean inHours, String closedCaption, TimeSlot slot, TimeSlot mustBeFree,
                       int arrivalMinutes) {
    }

    private static final Duration ROUND_TO = Duration.ofMinutes(5);

    private final CartReader reader;
    private final CatalogueService catalogue;
    private final MaidRepository maids;
    private final AvailabilityService availability;
    private final RuleBook rules;
    private final Clock clock;
    private final ZoneId zone;

    CartTimes(CartReader reader, CatalogueService catalogue, MaidRepository maids, AvailabilityService availability,
              RuleBook rules, Clock clock, ZoneId zone) {
        this.reader = reader;
        this.catalogue = catalogue;
        this.maids = maids;
        this.availability = availability;
        this.rules = rules;
        this.clock = clock;
        this.zone = zone;
    }

    /** The visit's length: the tasks' minutes added up, rounded up to 30. */
    static int visitMinutes(int totalMinutes) {
        return ((totalMinutes + 29) / 30) * 30;
    }

    /** Instant, and the times on offer over the booking window, by day and part of the day. */
    CartService.SlotsView slots(String city, List<CartService.Item> items) {
        Cart cart = reader.read(city, items);
        RuleSet current = rules.current();
        SlotRules slotRules = current.slots();
        String note = Words.say("cart.slots.note", "minutes", slotRules.arrivalWindowMinutes());
        List<Maid> candidates = reader.candidates(cart);
        String problem = reader.problem(cart, candidates);
        if (problem != null) {
            return new CartService.SlotsView(new CartService.InstantView(false, Words.say("cart.instant.title"),
                    Words.say("cart.instant.notForCart")), problem, List.of(), note, null);
        }
        Instant now = clock.instant();
        Duration length = Duration.ofMinutes(cart.visitMinutes());
        LocalDate today = now.atZone(zone).toLocalDate();
        TimeSlot window = TimeSlot.of(today.atStartOfDay(zone).toInstant(),
                today.plusDays(slotRules.daysAhead() + 1L).atStartOfDay(zone).toInstant());
        Map<String, List<TimeSlot>> busy = busyDuring(candidates, window);

        InstantPlan instant = instantPlan(cart.visitMinutes(), current, now);
        CartService.InstantView instantView = instantView(instant, candidates, busy, current.pricing());
        PricingRules pricing = current.pricing();
        boolean[] anyBoosted = {false};
        List<CartService.DayView> days = ChangeTimes.days(slotRules, now, zone, length, slot -> {
            Reach reach = reach(candidates, busy, slot, slot, pricing);
            if (reach == Reach.NONE) {
                return Optional.empty();
            }
            anyBoosted[0] |= reach == Reach.BOOSTED;
            String tag = reach == Reach.BOOSTED
                    ? Words.say("cart.slot.boost", "amount", Labels.rupees(pricing.boost()))
                    : pricing.surchargeFor(slot.start(), zone)
                            .map(s -> Words.say("cart.slot.surcharge", "amount", Labels.rupees(s.amount())))
                            .orElse("");
            return Optional.of(tag);
        });
        String notice = null;
        if (!instantView.available()) {
            notice = instant.inHours()
                    ? Words.say("cart.instant.allBusy")
                    : Words.say("cart.instant.hours", "from", Labels.hour(slotRules.firstStart()),
                            "to", Labels.hour(slotRules.lastEnd()));
        }
        if (days.isEmpty() && !instantView.available()) {
            notice = Words.say("cart.slots.none", "days", slotRules.daysAhead());
        }
        String boostNote = anyBoosted[0] || instantView.boosted() ? Words.say("cart.slots.boostNote") : null;
        return new CartService.SlotsView(instantView, notice, days, note, boostNote);
    }

    /**
     * Instant for the home screen: open when it is service hours and any professional in the city is free for a
     * short visit now.
     */
    CartService.InstantView instantFor(String cityId) {
        RuleSet current = rules.current();
        int shortest = catalogue.catalogue().services().stream()
                .mapToInt(s -> s.durations().get(0).minutes()).min().orElse(30);
        List<Maid> inCity = maids.findAll().stream().filter(Maid::isListed).filter(m -> m.isIn(cityId)).toList();
        InstantPlan plan = instantPlan(visitMinutes(shortest), current, clock.instant());
        Map<String, List<TimeSlot>> busy = plan.inHours() ? busyDuring(inCity, plan.mustBeFree()) : new HashMap<>();
        return instantView(plan, inCity, busy, current.pricing());
    }

    /** When the quoted visit starts: the picked time, or for Instant when the professional gets there; null if unknown. */
    Instant visitStart(Cart cart, CartService.Mode mode, Instant start, RuleSet current) {
        if (mode == CartService.Mode.SCHEDULED) {
            return start;
        }
        InstantPlan instant = instantNow(cart.visitMinutes(), current);
        return instant.inHours() ? instant.slot().start() : null;
    }

    /** Who can take the cart at the time being quoted; FREE when no time is picked yet. */
    Reach quotedReach(Cart cart, List<Maid> candidates, CartService.Mode mode, Instant start, RuleSet current) {
        if (candidates.isEmpty()) {
            return Reach.NONE;
        }
        int visit = cart.visitMinutes();
        if (mode == CartService.Mode.SCHEDULED) {
            if (start == null) {
                return Reach.FREE;
            }
            TimeSlot slot = TimeSlot.starting(start, Duration.ofMinutes(visit));
            return reach(candidates, busyDuring(candidates, slot), slot, slot, current.pricing());
        }
        InstantPlan instant = instantNow(visit, current);
        return instant.inHours()
                ? reach(candidates, busyDuring(candidates, instant.mustBeFree()), instant.slot(),
                        instant.mustBeFree(), current.pricing())
                : Reach.FREE;
    }

    /** An Instant visit of {@code visit} minutes asked for now. */
    InstantPlan instantNow(int visit, RuleSet current) {
        return instantPlan(visit, current, clock.instant());
    }

    /** The visit at a picked start, checked against the notice, the booking window and service hours. */
    TimeSlot scheduledSlot(Instant start, int visit, SlotRules slotRules) {
        if (start == null) {
            throw ValidationException.field("start", Words.say("cart.start.missing"));
        }
        Instant now = clock.instant();
        if (start.isBefore(now.plus(slotRules.minLead()))) {
            throw ValidationException.field("start", Words.say("cart.start.lead", "minutes", slotRules.minLeadMinutes()));
        }
        LocalDate today = now.atZone(zone).toLocalDate();
        ZonedDateTime local = start.atZone(zone);
        if (local.toLocalDate().isAfter(today.plusDays(slotRules.daysAhead() - 1L))) {
            throw ValidationException.field("start", Words.say("cart.start.ahead", "days", slotRules.daysAhead()));
        }
        TimeSlot slot = TimeSlot.starting(start, Duration.ofMinutes(visit));
        LocalTime from = local.toLocalTime();
        ZonedDateTime end = slot.end().atZone(zone);
        if (from.isBefore(slotRules.firstStart()) || !end.toLocalDate().equals(local.toLocalDate())
                || end.toLocalTime().isAfter(slotRules.lastEnd())) {
            throw ValidationException.field("start", Words.say("cart.start.hours",
                    "from", Labels.hour(slotRules.firstStart()), "to", Labels.hour(slotRules.lastEnd())));
        }
        return slot;
    }

    /** Each candidate's busy times that touch {@code range}, by professional id. */
    Map<String, List<TimeSlot>> busyDuring(List<Maid> candidates, TimeSlot range) {
        Map<String, List<TimeSlot>> busy = new HashMap<>();
        candidates.forEach(m -> busy.put(m.id(), availability.busySlots(m, range)));
        return busy;
    }

    /**
     * The one rule for who can take a visit: free for {@code mustBeFree} (the visit, and for Instant the trip
     * there), and working at {@code visit}, or open to boosts when boosts are on.
     */
    static Reach reach(List<Maid> candidates, Map<String, List<TimeSlot>> busy, TimeSlot visit, TimeSlot mustBeFree,
                       PricingRules pricing) {
        boolean boostable = false;
        for (Maid maid : candidates) {
            if (busy.getOrDefault(maid.id(), List.of()).stream().anyMatch(mustBeFree::overlaps)) {
                continue;
            }
            if (maid.worksAt(visit, false)) {
                return Reach.FREE;
            }
            boostable |= pricing.boostsOn() && maid.worksAt(visit, true);
        }
        return boostable ? Reach.BOOSTED : Reach.NONE;
    }

    InstantPlan instantPlan(int visit, RuleSet current, Instant now) {
        SlotRules slotRules = current.slots();
        Instant start = roundUp(now);
        Instant arrive = start.plus(slotRules.arrivalWindow());
        TimeSlot slot = TimeSlot.starting(arrive, Duration.ofMinutes(visit));
        TimeSlot mustBeFree = TimeSlot.of(start, slot.end());
        LocalDate day = start.atZone(zone).toLocalDate();
        Instant open = day.atTime(slotRules.firstStart()).atZone(zone).toInstant();
        Instant close = day.atTime(slotRules.lastEnd()).atZone(zone).toInstant();
        boolean inHours = !start.isBefore(open) && !slot.end().isAfter(close);
        String closed = null;
        if (!inHours) {
            String opens = Labels.hour(slotRules.firstStart());
            if (start.isBefore(open)) {
                closed = Words.say("cart.instant.back", "time", opens);
            } else if (arrive.plus(Duration.ofMinutes(30)).isAfter(close)) {
                closed = Words.say("cart.instant.backTomorrow", "time", opens);
            } else {
                closed = Words.say("cart.instant.tooLong", "time", Labels.hour(slotRules.lastEnd()));
            }
        }
        return new InstantPlan(inHours, closed, slot, mustBeFree, slotRules.arrivalWindowMinutes());
    }

    private CartService.InstantView instantView(InstantPlan plan, List<Maid> candidates,
                                                Map<String, List<TimeSlot>> busy, PricingRules pricing) {
        String title = Words.say("cart.instant.title");
        if (!plan.inHours()) {
            return new CartService.InstantView(false, title, plan.closedCaption());
        }
        return switch (reach(candidates, busy, plan.slot(), plan.mustBeFree(), pricing)) {
            case FREE -> new CartService.InstantView(true, title, pricing.surchargeFor(plan.slot().start(), zone)
                    .map(sc -> Words.say("cart.instant.free.busyTime", "minutes", plan.arrivalMinutes(),
                            "amount", Labels.rupees(sc.amount())))
                    .orElse(Words.say("cart.instant.free", "minutes", plan.arrivalMinutes())));
            case BOOSTED -> new CartService.InstantView(true, title, Words.say("cart.instant.boosted", "minutes",
                    plan.arrivalMinutes(), "amount", Labels.rupees(pricing.boost())), true);
            case NONE -> new CartService.InstantView(false, title, Words.say("cart.instant.none"));
        };
    }

    /** Now, rounded up to the next 5 minutes. */
    static Instant roundUp(Instant now) {
        long step = ROUND_TO.toSeconds();
        long seconds = now.getEpochSecond() + (now.getNano() > 0 ? 1 : 0);
        long rounded = ((seconds + step - 1) / step) * step;
        return Instant.ofEpochSecond(rounded);
    }
}
