package com.example.maidbooking.application;

import com.example.maidbooking.domain.catalogue.CatalogueItem;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * A checked cart: the city, each task priced for it, the tasks' minutes added up and the skills they need. Made
 * only by {@link CartReader}, so every cart the quote, the times and checkout see has passed its checks.
 */
record Cart(City city, List<Priced> items, int totalMinutes, Set<Skill> skills) {

    /** One task: the catalogue item, the length picked, and its price and MRP in the cart's city. */
    record Priced(CatalogueItem item, int minutes, BigDecimal price, BigDecimal mrp) {
    }

    BigDecimal itemTotal() {
        return items.stream().map(Priced::price).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
    }

    BigDecimal mrpTotal() {
        return items.stream().map(Priced::mrp).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2);
    }

    /** The visit's length: the tasks' minutes rounded up to 30. */
    int visitMinutes() {
        return CartTimes.visitMinutes(totalMinutes);
    }

    CartService.Summary summary() {
        List<String> names = items.stream().map(p -> p.item().name()).toList();
        return new CartService.Summary(Labels.plural(names.size(), "service", "services"), String.join(", ", names),
                Labels.minutes(totalMinutes), totalMinutes);
    }
}
