package com.example.maidbooking.application;

import com.example.maidbooking.application.port.CatalogueRepository;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.example.maidbooking.domain.catalogue.CatalogueItem;
import com.example.maidbooking.domain.catalogue.CatalogueVersion;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The catalogue's versions: the one in force (the newest), and admins' changes, each published as the next version
 * at once. The first time the store is empty, version 1 is saved from {@code starting} (the content file). A change
 * names the version it started from: if someone published since, it is refused, so one admin can't quietly undo
 * another's change.
 */
public final class CatalogueBook {

    private static final Pattern SERVICE_ID = Pattern.compile("[a-z0-9]+(-[a-z0-9]+)*");

    /**
     * One service as an admin edits it. A new {@code id} adds a service. Ratings, "How it works", questions and
     * pairings are kept as they are (a new service starts without them).
     *
     * @param baseVersion the catalogue version the admin started from
     * @param image       one of the catalogue's pictures ({@link #images()})
     * @param hidden      stop selling it: customers no longer see it; bookings made with it keep its name
     */
    public record ServiceDraft(int baseVersion, String note, String id, String name, String category, Skill skill,
                               String image, String badge, String summary, List<CatalogueItem.DurationPrice> durations,
                               int defaultMinutes, List<String> included, List<String> excluded, boolean hidden) {
    }

    private final CatalogueRepository repository;
    private final Clock clock;
    private final Supplier<Catalogue> starting;
    private final AuditTrail audit;
    /** Versions are never edited, so the newest is kept until this instance publishes another. */
    private volatile CatalogueVersion cached;

    public CatalogueBook(CatalogueRepository repository, Clock clock, Supplier<Catalogue> starting, AuditTrail audit) {
        this.repository = repository;
        this.clock = clock;
        this.starting = starting;
        this.audit = audit;
    }

    /** The version in force: the newest. */
    public CatalogueVersion current() {
        CatalogueVersion version = cached;
        if (version == null) {
            version = repository.latest().orElseGet(this::seed);
            cached = version;
        }
        return version;
    }

    /** Every version, newest first. */
    public List<CatalogueVersion> history() {
        current(); // saves version 1 on first use
        return repository.findAll();
    }

    /** The pictures a service can use: those the catalogue already has, in order. */
    public List<String> images() {
        Catalogue catalogue = current().catalogue();
        Set<String> images = new LinkedHashSet<>();
        catalogue.services().forEach(s -> images.add(s.image()));
        catalogue.skills().values().forEach(s -> images.add(s.image()));
        images.add(catalogue.heroImage());
        images.remove(null);
        return List.copyOf(images);
    }

    /** Adds or changes one service, as the next version. */
    public synchronized CatalogueVersion saveService(Principal admin, ServiceDraft draft) {
        admin.require(Role.ADMIN);
        Catalogue catalogue = current().catalogue();
        String id = draft.id() == null ? "" : draft.id().strip();
        Optional<CatalogueItem> existing = catalogue.item(id);
        if (existing.isEmpty() && (!SERVICE_ID.matcher(id).matches() || id.length() > 40)) {
            throw ValidationException.field("id", "A new service's id is lowercase letters, digits and dashes, like deep-cleaning");
        }
        if (draft.image() == null || !images().contains(draft.image())) {
            throw ValidationException.field("image", "Pick one of the catalogue's pictures");
        }
        CatalogueItem item = new CatalogueItem(id, strip(draft.name()), draft.category(), draft.skill(), draft.image(),
                draft.badge(), existing.map(CatalogueItem::rating).orElse(0.0),
                existing.map(CatalogueItem::ratingCount).orElse(0), draft.durations(), draft.defaultMinutes(),
                draft.summary(), lines(draft.included()), lines(draft.excluded()),
                existing.map(CatalogueItem::steps).orElse(List.of()), existing.map(CatalogueItem::faqs).orElse(List.of()),
                existing.map(CatalogueItem::pairsWith).orElse(List.of()), draft.hidden());
        String action = existing.isEmpty() ? "Added " : draft.hidden() && !existing.get().hidden() ? "Stopped selling "
                : !draft.hidden() && existing.get().hidden() ? "Selling again: " : "Changed ";
        return publish(admin, draft.baseVersion(), draft.note(), catalogue.withService(item),
                action + item.name());
    }

    /**
     * Sets how prices scale by city: {@code factors} by city id (cities left out use {@code defaultFactor}), as the
     * next version.
     */
    public synchronized CatalogueVersion savePriceFactors(Principal admin, int baseVersion, String note,
                                                         BigDecimal defaultFactor, Map<String, BigDecimal> factors) {
        admin.require(Role.ADMIN);
        Map<String, BigDecimal> checked = new LinkedHashMap<>();
        (factors == null ? Map.<String, BigDecimal>of() : factors).forEach((city, factor) -> {
            String id = Cities.byId(city).orElseThrow(() -> ValidationException.field("priceFactors",
                    "Pick cities from the list: " + city + " isn't one")).id();
            checked.put(id, factor);
        });
        if (defaultFactor == null) {
            throw ValidationException.field("defaultPriceFactor", "Set the price factor for other cities");
        }
        return publish(admin, baseVersion, note, current().catalogue().withPriceFactors(defaultFactor, checked),
                "City prices changed");
    }

    private CatalogueVersion publish(Principal admin, int baseVersion, String note, Catalogue next, String summary) {
        if (note == null || note.isBlank()) {
            throw ValidationException.field("note", "Say what changed and why: it goes in the version history");
        }
        CatalogueVersion now = current();
        if (baseVersion != now.version()) {
            throw new ConflictException("Version " + now.version() + " of the catalogue was published after you "
                    + "started. Reload to see it, then make your change again", "CATALOGUE_CHANGED");
        }
        CatalogueVersion version = new CatalogueVersion(now.version() + 1, clock.instant(), admin.accountId(), note,
                next);
        boolean saved = repository.insert(version);
        cached = null;
        if (!saved) {
            throw new ConflictException("Version " + version.version() + " of the catalogue was just published by "
                    + "someone else: try again", "CATALOGUE_CHANGED");
        }
        audit.record(admin, "CATALOGUE_PUBLISHED", "catalogue", "v" + version.version(),
                Map.of("change", summary, "note", version.note()));
        return version;
    }

    private synchronized CatalogueVersion seed() {
        return repository.latest().orElseGet(() -> {
            CatalogueVersion first = new CatalogueVersion(1, Instant.EPOCH, "system", "Starting catalogue",
                    starting.get());
            repository.insert(first);
            return repository.latest().orElse(first);
        });
    }

    private static String strip(String text) {
        return text == null ? null : text.strip();
    }

    /** Non-blank lines, trimmed. */
    private static List<String> lines(List<String> lines) {
        return lines == null ? List.of() : lines.stream().map(String::strip).filter(l -> !l.isEmpty()).toList();
    }
}
