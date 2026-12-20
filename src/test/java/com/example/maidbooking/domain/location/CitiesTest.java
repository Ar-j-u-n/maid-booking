package com.example.maidbooking.domain.location;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class CitiesTest {

    private static String id(Optional<City> city) {
        return city.map(City::id).orElse(null);
    }

    @Test
    void theCatalogueHasThirtyCitiesWithDistinctIdsNamesAndPincodePrefixes() {
        assertThat(Cities.all()).hasSize(30);
        assertThat(Cities.all().stream().map(City::id).collect(Collectors.toSet())).hasSize(30);
        assertThat(Cities.all().stream().flatMap(c -> c.pincodePrefixes().stream()).toList())
                .doesNotHaveDuplicates()
                .allMatch(prefix -> prefix.matches("[1-9][0-9]{2}"));
        assertThat(Cities.all().get(0).id()).isEqualTo("bengaluru");
        assertThat(Cities.byId("goa")).get().extracting(City::aliases).asList()
                .containsExactly("Panaji", "Panjim", "Margao", "Vasco da Gama");
    }

    @Test
    void namesAndAliasesIgnoreCaseSpacesAndPunctuation() {
        assertThat(id(Cities.byName("Bangalore"))).isEqualTo("bengaluru");
        assertThat(id(Cities.byName("  BOMBAY "))).isEqualTo("mumbai");
        assertThat(id(Cities.byName("navi-mumbai"))).isEqualTo("mumbai");
        assertThat(id(Cities.byName("Pimpri Chinchwad"))).isEqualTo("pune");
        assertThat(id(Cities.byName("vasco-da-gama"))).isEqualTo("goa");
        assertThat(id(Cities.byName("new delhi"))).isEqualTo("delhi");
        assertThat(id(Cities.byName("Shimla"))).isNull();
        assertThat(id(Cities.byName("--"))).isNull();
    }

    @Test
    void pincodesMatchByTheirFirstThreeDigits() {
        assertThat(id(Cities.byPincode("560038"))).isEqualTo("bengaluru");
        assertThat(id(Cities.byPincode("562 125"))).isEqualTo("bengaluru");
        assertThat(id(Cities.byPincode("603103"))).isEqualTo("chennai");
        assertThat(id(Cities.byPincode("171001"))).isNull(); // Shimla
        assertThat(id(Cities.byPincode("056003"))).isNull();
        assertThat(id(Cities.byPincode("56003"))).isNull();
    }

    @Test
    void aPointMatchesTheNearestCentreWithinFortyKilometres() {
        assertThat(Cities.distanceKm(12.9716, 77.5946, 13.0827, 80.2707)).isBetween(285.0, 295.0);
        assertThat(id(Cities.nearest(12.9698, 77.7500))).isEqualTo("bengaluru"); // Whitefield, ~17 km
        assertThat(id(Cities.nearest(28.4089, 77.3178))).isEqualTo("noida"); // Faridabad, ~16 km from Noida
        assertThat(id(Cities.nearest(31.1048, 77.1734))).isNull(); // Shimla
        assertThat(id(Cities.nearest(12.9716, 77.5946 + 0.5))).isNull(); // ~54 km east of Bengaluru
    }

    @Test
    void matchTriesNameThenPincodeThenLocation() {
        assertThat(id(Cities.match("Mumbai", "560001", 28.6, 77.2))).isEqualTo("mumbai");
        assertThat(id(Cities.match("Somewhere", "560001", 28.6, 77.2))).isEqualTo("bengaluru");
        assertThat(id(Cities.match(null, null, 28.6, 77.2))).isEqualTo("delhi");
        assertThat(id(Cities.match(null, null, null, null))).isNull();
        assertThatThrownBy(() -> Cities.require("atlantis", "city"))
                .isInstanceOf(ValidationException.class).hasMessage("city: pick a city from the list");
    }
}
