package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.Fixtures;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The small rules the cart's collaborators share: visit length, Instant's start, repeats, who is tried first. */
class CartPiecesTest {

    @Test
    void aVisitIsTheTasksMinutesRoundedUpToHalfAnHour() {
        assertThat(CartTimes.visitMinutes(30)).isEqualTo(30);
        assertThat(CartTimes.visitMinutes(31)).isEqualTo(60);
        assertThat(CartTimes.visitMinutes(90)).isEqualTo(90);
        assertThat(CartService.visitMinutes(70)).isEqualTo(CartTimes.visitMinutes(70));
    }

    @Test
    void instantCountsFromNowRoundedUpToFiveMinutes() {
        assertThat(CartTimes.roundUp(Instant.parse("2027-01-04T03:30:00Z"))).isEqualTo("2027-01-04T03:30:00Z");
        assertThat(CartTimes.roundUp(Instant.parse("2027-01-04T03:30:00.001Z"))).isEqualTo("2027-01-04T03:35:00Z");
        assertThat(CartTimes.roundUp(Instant.parse("2027-01-04T03:34:59Z"))).isEqualTo("2027-01-04T03:35:00Z");
    }

    @Test
    void repeatsAreOneOfTheChoicesAndOnlyBookingRefusesOthers() {
        assertThat(CartRepeats.of(null, true)).isEqualTo(1);
        assertThat(CartRepeats.of(4, true)).isEqualTo(4);
        assertThat(CartRepeats.of(3, false)).isEqualTo(1);
        assertThatThrownBy(() -> CartRepeats.of(3, true)).isInstanceOf(ValidationException.class);
    }

    @Test
    void theProfessionalAskedForIsTriedFirstOnlyIfTheyCanTakeIt() {
        Maid asha = Fixtures.maid().name("Asha").build();
        Maid bina = Fixtures.maid().name("Bina").build();
        Maid chitra = Fixtures.maid().name("Chitra").build();
        List<Maid> ranked = List.of(asha, bina, chitra);

        assertThat(CartCheckout.preferFirst(ranked, chitra.id())).containsExactly(chitra, asha, bina);
        assertThat(CartCheckout.preferFirst(ranked, "someone-else")).containsExactly(asha, bina, chitra);
        assertThat(CartCheckout.preferFirst(ranked, null)).isSameAs(ranked);
    }
}
