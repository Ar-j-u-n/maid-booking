package com.example.maidbooking.domain.booking;

import static com.example.maidbooking.support.Fixtures.NOW;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import java.util.List;
import org.junit.jupiter.api.Test;

class BookingTest {

    private final Booking booking = Booking.create("maid", "cust", BookingType.RECURRING, Skill.CLEANING,
            List.of(slot("2027-01-05T10:00", "2027-01-05T12:00"), slot("2027-01-12T10:00", "2027-01-12T12:00")),
            Pricing.perHour("300"), NOW);

    @Test
    void newBookingAwaitsPaymentAndPricesEachOccurrence() {
        assertThat(booking.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.occurrences()).extracting(BookingOccurrence::price)
                .allSatisfy(price -> assertThat(price).isEqualByComparingTo("600.00"));
    }

    @Test
    void statusIsDerivedFromOccurrences() {
        String first = booking.occurrences().get(0).id();
        String second = booking.occurrences().get(1).id();

        Booking oneConfirmed = booking.confirm(first);
        assertThat(oneConfirmed.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);

        Booking secondCancelled = oneConfirmed.cancel(List.of(second));
        assertThat(secondCancelled.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(secondCancelled.activeSlots()).hasSize(1);

        assertThat(secondCancelled.cancel(List.of(first)).status()).isEqualTo(BookingStatus.CANCELLED);
    }

    @Test
    void illegalTransitionsAreRefused() {
        String id = booking.occurrences().get(0).id();
        Booking cancelled = booking.cancel(List.of(id));
        Booking confirmed = booking.confirm(id);

        assertThatThrownBy(() -> cancelled.confirm(id)).isInstanceOf(InvalidStateTransitionException.class);
        assertThatThrownBy(() -> cancelled.cancel(List.of(id))).isInstanceOf(InvalidStateTransitionException.class);
        assertThatThrownBy(() -> confirmed.confirm(id)).isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void changesReturnANewBookingAndLeaveTheOriginalUntouched() {
        booking.cancel(List.of(booking.occurrences().get(0).id()));

        assertThat(booking.occurrences()).allMatch(BookingOccurrence::isActive);
    }
}
