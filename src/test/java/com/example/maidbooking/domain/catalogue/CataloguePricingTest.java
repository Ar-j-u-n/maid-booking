package com.example.maidbooking.domain.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.infrastructure.content.ClasspathContentSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CataloguePricingTest {

    private static CatalogueItem item(String id, List<String> pairs, CatalogueItem.DurationPrice... durations) {
        return new CatalogueItem(id, "Task " + id, "cleaning", Skill.CLEANING, "/media/x.jpg", null, 4.5, 10,
                List.of(durations), 0, "", null, null, null, null, pairs);
    }

    private static CatalogueItem.DurationPrice d(int minutes, int price, int mrp) {
        return new CatalogueItem.DurationPrice(minutes, BigDecimal.valueOf(price), BigDecimal.valueOf(mrp));
    }

    private static Catalogue catalogue(CatalogueItem... items) {
        return new Catalogue(List.of(new Catalogue.Category("cleaning", "Cleaning")), List.of(items),
                Map.of("bengaluru", new BigDecimal("1.0"), "Pune", new BigDecimal("0.95")), new BigDecimal("0.9"),
                null, null, "/media/hero.jpg");
    }

    @Test
    void pricesScaleByTheCityFactorToTheWholeRupee() {
        CatalogueItem mopping = item("mopping", List.of(), d(60, 79, 250), d(30, 47, 125));
        Catalogue catalogue = catalogue(mopping);
        CatalogueItem.DurationPrice half = mopping.duration(30).orElseThrow();

        assertThat(catalogue.price(half, "bengaluru")).isEqualByComparingTo("47");
        assertThat(catalogue.mrp(half, "bengaluru")).isEqualByComparingTo("125");
        // Not listed: the default factor. 47 x 0.9 = 42.3; 125 x 0.9 = 112.5 rounds half up.
        assertThat(catalogue.price(half, "jaipur")).isEqualByComparingTo("42");
        assertThat(catalogue.mrp(half, "jaipur")).isEqualByComparingTo("113");
        // City ids are matched without case. 79 x 0.95 = 75.05.
        assertThat(catalogue.price(mopping.duration(60).orElseThrow(), "pune")).isEqualByComparingTo("75");
    }

    @Test
    void durationsAreSortedAndTheDefaultIsTheShortest() {
        CatalogueItem mopping = item("mopping", List.of(), d(90, 115, 375), d(30, 47, 125), d(60, 79, 250));
        assertThat(mopping.minutesAllowed()).containsExactly(30, 60, 90);
        assertThat(mopping.defaultMinutes()).isEqualTo(30);
        assertThat(mopping.longerThan(30).orElseThrow().minutes()).isEqualTo(60);
        assertThat(mopping.longerThan(90)).isEmpty();
        assertThat(mopping.allows(45)).isFalse();
        // An MRP below the price reads as the price.
        assertThat(d(30, 50, 40).mrp()).isEqualByComparingTo("50");
    }

    @Test
    void aBrokenCatalogueIsRefused() {
        assertThatThrownBy(() -> catalogue(item("a", List.of("ghost"), d(30, 47, 125))))
                .isInstanceOf(ValidationException.class).hasMessageContaining("ghost");
        assertThatThrownBy(() -> catalogue(item("a", List.of(), d(30, 47, 125)), item("a", List.of(), d(30, 1, 1))))
                .isInstanceOf(ValidationException.class).hasMessageContaining("twice");
        assertThatThrownBy(() -> item("a", List.of(), d(30, 47, 125), d(30, 50, 125)))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> new CatalogueItem("a", "A", "cleaning", Skill.CLEANING, null, null, 4.5, 1,
                List.of(d(30, 47, 125)), 60, null, null, null, null, null, null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("default length");
        assertThatThrownBy(() -> d(20, 47, 125)).isInstanceOf(ValidationException.class);
    }

    @Test
    void theShippedCatalogueReadsAndCoversEveryKindOfHelp() {
        Catalogue shipped = new ClasspathContentSource().catalogue();
        assertThat(shipped.services()).hasSizeGreaterThanOrEqualTo(16);
        assertThat(shipped.categories()).extracting(Catalogue.Category::id)
                .containsExactly("cleaning", "kitchen", "laundry", "home-help", "care");
        assertThat(shipped.services()).extracting(CatalogueItem::skill)
                .contains(Skill.CLEANING, Skill.DISHWASHING, Skill.COOKING, Skill.LAUNDRY, Skill.BABYSITTING,
                        Skill.ELDER_CARE);
        assertThat(shipped.services()).allSatisfy(s -> {
            assertThat(s.steps()).hasSize(3);
            assertThat(s.faqs()).hasSizeBetween(3, 4);
            assertThat(s.pairsWith()).hasSize(3);
            assertThat(s.included()).isNotEmpty();
            assertThat(s.excluded()).isNotEmpty();
            assertThat(s.image()).startsWith("/media/");
        });
        assertThat(shipped.item("hourly-help").orElseThrow().minutesAllowed()).containsExactly(60, 90, 120, 180, 240);
        assertThat(shipped.factor("mumbai")).isEqualByComparingTo("1.0");
        assertThat(shipped.factor("jaipur")).isEqualByComparingTo("0.9");
    }
}
