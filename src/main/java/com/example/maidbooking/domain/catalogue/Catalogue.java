package com.example.maidbooking.domain.catalogue;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Everything customers can book, as content: categories, services (tasks) with their lengths and prices, how each
 * skill is shown, the home screen's extra sections, and a price factor per city (metros 1.0, others less). A
 * service's price in a city is its base price times the city's factor, to the whole rupee.
 *
 * @param priceFactors     city id to factor; cities not listed use {@code defaultPriceFactor}
 * @param skills           how each skill is named and pictured (for bookings made before the catalogue)
 * @param sections         home sections shown before "all services", e.g. "Popular"
 * @param heroImage        the home screen's main picture
 */
public record Catalogue(List<Category> categories, List<CatalogueItem> services, Map<String, BigDecimal> priceFactors,
                        BigDecimal defaultPriceFactor, Map<Skill, SkillInfo> skills, List<Section> sections,
                        String heroImage) {

    public record Category(String id, String name) {
    }

    public record SkillInfo(String name, String image) {
    }

    public record Section(String title, String subtitle, List<String> serviceIds) {

        public Section {
            serviceIds = serviceIds == null ? List.of() : List.copyOf(serviceIds);
        }
    }

    public Catalogue {
        categories = List.copyOf(categories == null ? List.of() : categories);
        services = List.copyOf(services == null ? List.of() : services);
        if (services.stream().allMatch(CatalogueItem::hidden)) {
            throw new ValidationException("The catalogue needs at least one service on sale");
        }
        Set<String> categoryIds = new HashSet<>();
        categories.forEach(c -> categoryIds.add(c.id()));
        Set<String> ids = new HashSet<>();
        for (CatalogueItem item : services) {
            if (!ids.add(item.id())) {
                throw new ValidationException("Service " + item.id() + " is listed twice");
            }
            if (!categoryIds.contains(item.category())) {
                throw new ValidationException("Service " + item.id() + " is in an unknown category " + item.category());
            }
        }
        for (CatalogueItem item : services) {
            for (String other : item.pairsWith()) {
                if (!ids.contains(other) || other.equals(item.id())) {
                    throw new ValidationException("Service " + item.id() + " pairs with unknown " + other);
                }
            }
        }
        Map<String, BigDecimal> factors = new LinkedHashMap<>();
        if (priceFactors != null) {
            priceFactors.forEach((city, factor) -> factors.put(city.toLowerCase(Locale.ROOT), checkFactor(factor)));
        }
        priceFactors = Map.copyOf(factors);
        defaultPriceFactor = defaultPriceFactor == null ? BigDecimal.ONE : checkFactor(defaultPriceFactor);
        Map<Skill, SkillInfo> skillMap = new EnumMap<>(Skill.class);
        if (skills != null) {
            skillMap.putAll(skills);
        }
        skills = Map.copyOf(skillMap);
        sections = sections == null ? List.of() : List.copyOf(sections);
        for (Section section : sections) {
            section.serviceIds().stream().filter(id -> !ids.contains(id)).findFirst().ifPresent(id -> {
                throw new ValidationException("Section " + section.title() + " lists unknown service " + id);
            });
        }
    }

    /**
     * What customers see: the services not hidden, pairing and listed in sections only with each other. Bookings
     * already made keep their names from the full catalogue.
     */
    public Catalogue onSale() {
        List<CatalogueItem> shown = services.stream().filter(s -> !s.hidden()).toList();
        if (shown.size() == services.size()) {
            return this;
        }
        Set<String> kept = new HashSet<>();
        shown.forEach(s -> kept.add(s.id()));
        return new Catalogue(categories, shown.stream().map(s -> s.pairingOnlyWith(kept)).toList(), priceFactors,
                defaultPriceFactor, skills, sections.stream()
                        .map(s -> new Section(s.title(), s.subtitle(), s.serviceIds().stream().filter(kept::contains).toList()))
                        .filter(s -> !s.serviceIds().isEmpty()).toList(),
                heroImage);
    }

    /** This catalogue with {@code item} in place of the service with its id, or added at the end. */
    public Catalogue withService(CatalogueItem item) {
        List<CatalogueItem> next = new java.util.ArrayList<>(services);
        int at = serviceIds().indexOf(item.id());
        if (at >= 0) {
            next.set(at, item);
        } else {
            next.add(item);
        }
        return new Catalogue(categories, next, priceFactors, defaultPriceFactor, skills, sections, heroImage);
    }

    /** This catalogue with new city price factors. */
    public Catalogue withPriceFactors(BigDecimal defaultFactor, Map<String, BigDecimal> factors) {
        return new Catalogue(categories, services, factors, defaultFactor, skills, sections, heroImage);
    }

    public Optional<CatalogueItem> item(String id) {
        return id == null ? Optional.empty() : services.stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public BigDecimal factor(String cityId) {
        return cityId == null ? defaultPriceFactor
                : priceFactors.getOrDefault(cityId.toLowerCase(Locale.ROOT), defaultPriceFactor);
    }

    /** What the length costs in the city, in whole rupees. */
    public BigDecimal price(CatalogueItem.DurationPrice duration, String cityId) {
        return scale(duration.price(), cityId);
    }

    /** The struck-out price for the length in the city, in whole rupees. */
    public BigDecimal mrp(CatalogueItem.DurationPrice duration, String cityId) {
        return scale(duration.mrp(), cityId);
    }

    public List<String> serviceIds() {
        return services.stream().map(CatalogueItem::id).toList();
    }

    private BigDecimal scale(BigDecimal base, String cityId) {
        return base.multiply(factor(cityId)).setScale(0, RoundingMode.HALF_UP);
    }

    private static BigDecimal checkFactor(BigDecimal factor) {
        if (factor == null || factor.signum() <= 0 || factor.compareTo(BigDecimal.valueOf(3)) > 0) {
            throw new ValidationException("A city price factor must be above 0 and at most 3");
        }
        return factor;
    }
}
