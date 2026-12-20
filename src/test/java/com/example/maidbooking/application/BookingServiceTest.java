package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.maid;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingRequest;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.booking.BookingType;
import com.example.maidbooking.domain.booking.RecurrenceRule;
import com.example.maidbooking.domain.booking.RecurrenceRule.Frequency;
import com.example.maidbooking.domain.booking.SlotUnavailableException;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class BookingServiceTest {

    private final TestApp app = new TestApp();
    private final Maid asha = app.add(maid().build());

    @Test
    void scheduledBookingReservesTheSlotAndAwaitsPayment() {
        Booking booking = app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

        assertThat(booking.type()).isEqualTo(BookingType.SCHEDULED);
        assertThat(booking.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.activeTotal()).isEqualByComparingTo("600.00");
        assertThat(app.availability.isAvailable(asha, slot("2027-01-05T11:00", "2027-01-05T11:30"))).isFalse();
    }

    @Test
    void overlappingBookingIsRejectedButABackToBackOneIsAccepted() {
        app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

        assertThatThrownBy(() -> app.bookScheduled(asha, "2027-01-05T11:30", "2027-01-05T13:00"))
                .isInstanceOfSatisfying(SlotUnavailableException.class, e ->
                        assertThat(e.slots()).containsExactly(slot("2027-01-05T11:30", "2027-01-05T13:00")));
        assertThat(app.bookScheduled(asha, "2027-01-05T12:00", "2027-01-05T13:00")).isNotNull();
    }

    @Test
    void slotOutsideWorkingHoursIsRejected() {
        assertThatThrownBy(() -> app.bookScheduled(asha, "2027-01-05T19:00", "2027-01-05T21:00"))
                .isInstanceOf(SlotUnavailableException.class);
        assertThatThrownBy(() -> app.bookScheduled(asha, "2027-01-10T10:00", "2027-01-10T12:00"))
                .isInstanceOf(SlotUnavailableException.class);
    }

    @Test
    void unknownMaidAndUnofferedServiceAreRejected() {
        assertThatThrownBy(() -> app.bookingService.book(BookingRequest.scheduled("nobody", "c", Skill.CLEANING,
                Fixtures.ist("2027-01-05T10:00"), Fixtures.ist("2027-01-05T12:00"))))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> app.bookingService.book(BookingRequest.scheduled(asha.id(), "c", Skill.BABYSITTING,
                Fixtures.ist("2027-01-05T10:00"), Fixtures.ist("2027-01-05T12:00"))))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("does not offer BABYSITTING");
    }

    @Test
    void instantBookingStartsNowWhenTheMaidIsWorking() {
        app.clock.set(Fixtures.ist("2027-01-04T10:00"));

        Booking booking = app.bookingService.book(BookingRequest.instant(asha.id(), "c", Skill.COOKING, 60));

        assertThat(booking.occurrences().get(0).slot())
                .isEqualTo(TimeSlot.starting(Fixtures.ist("2027-01-04T10:00"), Duration.ofHours(1)));
    }

    @Test
    void instantBookingIsRejectedOutsideWorkingHours() {
        app.clock.set(Fixtures.ist("2027-01-04T21:00"));

        assertThatThrownBy(() -> app.bookingService.book(BookingRequest.instant(asha.id(), "c", Skill.COOKING, 60)))
                .isInstanceOf(SlotUnavailableException.class);
    }

    @Test
    void recurringBookingCreatesOneOccurrencePerRepetition() {
        Booking booking = app.bookRecurring(asha, "2027-01-05T10:00", "2027-01-05T12:00",
                RecurrenceRule.times(Frequency.WEEKLY, 4));

        assertThat(booking.occurrences()).hasSize(4);
        assertThat(booking.activeTotal()).isEqualByComparingTo("2400.00");
        assertThat(app.availability.isAvailable(asha, slot("2027-01-26T10:00", "2027-01-26T11:00"))).isFalse();
    }

    @Test
    void recurringBookingIsAllOrNothingWhenOneOccurrenceClashes() {
        app.bookScheduled(asha, "2027-01-19T11:00", "2027-01-19T12:00");

        assertThatThrownBy(() -> app.bookRecurring(asha, "2027-01-05T10:00", "2027-01-05T12:00",
                RecurrenceRule.times(Frequency.WEEKLY, 4)))
                .isInstanceOfSatisfying(SlotUnavailableException.class, e ->
                        assertThat(e.slots()).containsExactly(slot("2027-01-19T10:00", "2027-01-19T12:00")));
        assertThat(app.availability.isAvailable(asha, slot("2027-01-05T10:00", "2027-01-05T12:00")))
                .as("no part of the rejected series was saved").isTrue();
    }

    @Test
    void differentMaidsCanBeBookedForTheSameTime() {
        Maid bina = app.add(maid().name("Bina").build());

        app.bookScheduled(asha, "2027-01-05T10:00", "2027-01-05T12:00");

        assertThat(app.bookScheduled(bina, "2027-01-05T10:00", "2027-01-05T12:00")).isNotNull();
    }
}
