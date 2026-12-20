package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.example.maidbooking.domain.catalogue.CatalogueItem;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Reads the app's cart lines into a priced {@link Cart}, and says who could take it: the listed professionals in
 * the city with every skill it needs, or, when nobody can or the cart is too big, why not.
 */
final class CartReader {

    private final CatalogueService catalogue;
    private final MaidRepository maids;
    private final CartService.Limits limits;

    CartReader(CatalogueService catalogue, MaidRepository maids, CartService.Limits limits) {
        this.catalogue = catalogue;
        this.maids = maids;
        this.limits = limits;
    }

    /** Checks every line; a form error per bad line ({@code items[0].minutes}). */
    Cart read(String city, List<CartService.Item> items) {
        City place = CatalogueService.city(city);
        if (items == null || items.isEmpty()) {
            throw ValidationException.field("items", Words.say("cart.items.empty"));
        }
        Catalogue all = catalogue.catalogue();
        Map<String, String> errors = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        List<Cart.Priced> priced = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            CartService.Item line = items.get(i);
            String field = "items[" + i + "]";
            if (line == null || line.serviceId() == null) {
                errors.put(field + ".serviceId", Words.say("cart.items.pick"));
                continue;
            }
            Optional<CatalogueItem> found = all.item(line.serviceId());
            if (found.isEmpty()) {
                errors.put(field + ".serviceId", Words.say("cart.items.gone"));
                continue;
            }
            CatalogueItem item = found.get();
            if (!seen.add(item.id())) {
                errors.put(field + ".serviceId", Words.say("cart.items.twice", "name", item.name()));
                continue;
            }
            int minutes = line.minutes() == null ? item.defaultMinutes() : line.minutes();
            Optional<CatalogueItem.DurationPrice> duration = item.duration(minutes);
            if (duration.isEmpty()) {
                errors.put(field + ".minutes", Words.say("cart.items.minutes", "name", item.name(), "choices",
                        item.minutesAllowed().stream().map(String::valueOf).collect(Collectors.joining(", "))));
                continue;
            }
            priced.add(new Cart.Priced(item, minutes, all.price(duration.get(), place.id()),
                    all.mrp(duration.get(), place.id())));
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(errors);
        }
        Set<Skill> skills = EnumSet.noneOf(Skill.class);
        priced.forEach(p -> skills.add(p.item().skill()));
        return new Cart(place, priced, priced.stream().mapToInt(Cart.Priced::minutes).sum(), skills);
    }

    /** The listed professionals in the cart's city who have every skill it needs. */
    List<Maid> candidates(Cart cart) {
        Predicate<Maid> hasAll = m -> cart.skills().stream().allMatch(m::offers);
        return maids.findAll().stream().filter(Maid::isListed).filter(m -> m.isIn(cart.city().id())).filter(hasAll)
                .toList();
    }

    /** Whether the cart has more tasks or minutes than one visit can. */
    boolean tooBig(Cart cart) {
        return cart.items().size() > limits.maxItems() || cart.totalMinutes() > limits.maxMinutes();
    }

    /** Why the cart can't be booked as it is, as a sentence; null when it can. */
    String problem(Cart cart, List<Maid> candidates) {
        if (cart.items().size() > limits.maxItems()) {
            return Words.say("cart.problem.items", "count", limits.maxItems());
        }
        if (cart.totalMinutes() > limits.maxMinutes()) {
            return Words.say("cart.problem.minutes", "most", Labels.minutes(limits.maxMinutes()));
        }
        if (candidates.isEmpty()) {
            boolean served = maids.findAll().stream().anyMatch(m -> m.isListed() && m.isIn(cart.city().id()));
            if (!served) {
                return Words.say("cart.problem.city", "city", cart.city().name());
            }
            return Words.say("cart.problem.skills", "city", cart.city().name());
        }
        return null;
    }
}
