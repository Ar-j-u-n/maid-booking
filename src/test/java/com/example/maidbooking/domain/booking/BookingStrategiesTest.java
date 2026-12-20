package com.example.maidbooking.domain.booking;

import static com.example.maidbooking.support.Fixtures.IST;
import static com.example.maidbooking.support.Fixtures.NOW;
import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.RecurrenceRule.Frequency;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class BookingStrategiesTest {

    @Nested
    class InstantBooking {

        private final InstantBookingStrategy strategy = new InstantBookingStrategy();

        @Test
        void startsNowForTheRequestedDuration() {
            List<TimeSlot> slots = strategy.plan(BookingRequest.instant("m", "c", Skill.CLEANING, 90), IST, NOW);

            assertThat(slots).containsExactly(TimeSlot.starting(NOW, Duration.ofMinutes(90)));
        }

        @Test
        void rejectsAStartTimeOrAMissingDuration() {
            BookingRequest withStart = new BookingRequest("m", "c", BookingType.INSTANT, Skill.CLEANING,
                    ist("2027-01-05T10:00"), ist("2027-01-05T11:00"), null, null);
            BookingRequest noDuration = new BookingRequest("m", "c", BookingType.INSTANT, Skill.CLEANING,
                    null, null, 0, null);

            assertThatThrownBy(() -> strategy.plan(withStart, IST, NOW)).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> strategy.plan(noDuration, IST, NOW)).isInstanceOf(ValidationException.class);
        }
    }

    @Nested
    class ScheduledBooking {

        private final ScheduledBookingStrategy strategy = new ScheduledBookingStrategy();

        @Test
        void returnsTheRequestedFutureWindow() {
            BookingRequest request = BookingRequest.scheduled("m", "c", Skill.CLEANING,
                    ist("2027-01-05T10:00"), ist("2027-01-05T12:00"));

            assertThat(strategy.plan(request, IST, NOW)).containsExactly(slot("2027-01-05T10:00", "2027-01-05T12:00"));
        }

        @Test
        void rejectsStartsInThePastOrRightNow() {
            BookingRequest past = BookingRequest.scheduled("m", "c", Skill.CLEANING,
                    ist("2027-01-03T10:00"), ist("2027-01-03T12:00"));
            BookingRequest atNow = BookingRequest.scheduled("m", "c", Skill.CLEANING, NOW, NOW.plusSeconds(3600));

            assertThatThrownBy(() -> strategy.plan(past, IST, NOW))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("future");
            assertThatThrownBy(() -> strategy.plan(atNow, IST, NOW)).isInstanceOf(ValidationException.class);
        }

        @Test
        void rejectsEndNotAfterStartAndMissingTimes() {
            BookingRequest backwards = BookingRequest.scheduled("m", "c", Skill.CLEANING,
                    ist("2027-01-05T12:00"), ist("2027-01-05T10:00"));
            BookingRequest missing = BookingRequest.scheduled("m", "c", Skill.CLEANING, ist("2027-01-05T12:00"), null);

            assertThatThrownBy(() -> strategy.plan(backwards, IST, NOW)).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> strategy.plan(missing, IST, NOW))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("start and end are required");
        }

        @Test
        void rejectsARecurrence() {
            BookingRequest request = new BookingRequest("m", "c", BookingType.SCHEDULED, Skill.CLEANING,
                    ist("2027-01-05T10:00"), ist("2027-01-05T12:00"), null, RecurrenceRule.times(Frequency.DAILY, 2));

            assertThatThrownBy(() -> strategy.plan(request, IST, NOW)).isInstanceOf(ValidationException.class);
        }
    }

    @Nested
    class RecurringBooking {

        private final RecurringBookingStrategy strategy = new RecurringBookingStrategy(Duration.ofDays(14));

        private BookingRequest weeklyFromTuesday(RecurrenceRule rule) {
            return BookingRequest.recurring("m", "c", Skill.CLEANING,
                    ist("2027-01-05T10:00"), ist("2027-01-05T12:00"), rule);
        }

        @Test
        void weeklyCountMaterializesThatManyOccurrencesAtTheSameLocalTime() {
            RecurringBookingStrategy wide = new RecurringBookingStrategy(Duration.ofDays(90));

            List<TimeSlot> slots = wide.plan(weeklyFromTuesday(RecurrenceRule.times(Frequency.WEEKLY, 4)), IST, NOW);

            assertThat(slots).containsExactly(
                    slot("2027-01-05T10:00", "2027-01-05T12:00"),
                    slot("2027-01-12T10:00", "2027-01-12T12:00"),
                    slot("2027-01-19T10:00", "2027-01-19T12:00"),
                    slot("2027-01-26T10:00", "2027-01-26T12:00"));
            assertThat(slots).allSatisfy(s -> assertThat(s.start().atZone(IST).toLocalTime()).isEqualTo(LocalTime.of(10, 0)));
        }

        @Test
        void openEndedRuleStopsAtTheHorizon() {
            // now = Mon 4 Jan 09:00, horizon 14 days → Mon 18 Jan 09:00; daily 10:00 from 5 Jan → 5..17 Jan
            List<TimeSlot> slots = strategy.plan(weeklyFromTuesday(RecurrenceRule.openEnded(Frequency.DAILY)), IST, NOW);

            assertThat(slots).hasSize(13);
            assertThat(slots.get(slots.size() - 1)).isEqualTo(slot("2027-01-17T10:00", "2027-01-17T12:00"));
        }

        @Test
        void countThatNeedsOccurrencesBeyondTheHorizonIsRejected() {
            assertThatThrownBy(() -> strategy.plan(weeklyFromTuesday(RecurrenceRule.times(Frequency.WEEKLY, 3)), IST, NOW))
                    .isInstanceOf(ValidationException.class)
                    .hasMessageContaining("horizon");
        }

        @Test
        void untilDateIsInclusive() {
            List<TimeSlot> slots = strategy.plan(
                    weeklyFromTuesday(RecurrenceRule.until(Frequency.WEEKLY, LocalDate.of(2027, 1, 12))), IST, NOW);

            assertThat(slots).hasSize(2);
        }

        @Test
        void rejectsBadRules() {
            assertThatThrownBy(() -> new RecurrenceRule(Frequency.WEEKLY, 2, LocalDate.of(2027, 2, 1)))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> RecurrenceRule.times(Frequency.WEEKLY, 0)).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> strategy.plan(
                    weeklyFromTuesday(RecurrenceRule.until(Frequency.WEEKLY, LocalDate.of(2027, 1, 1))), IST, NOW))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> strategy.plan(weeklyFromTuesday(null), IST, NOW))
                    .isInstanceOf(ValidationException.class);
        }

        @Test
        void firstOccurrenceMustBeInTheFuture() {
            BookingRequest past = BookingRequest.recurring("m", "c", Skill.CLEANING,
                    ist("2027-01-04T08:00"), ist("2027-01-04T08:30"), RecurrenceRule.times(Frequency.DAILY, 2));

            assertThatThrownBy(() -> strategy.plan(past, IST, NOW)).isInstanceOf(ValidationException.class);
        }
    }

    @Nested
    class Registry {

        @Test
        void dispatchesByTypeAndRejectsDuplicatesAndUnknownTypes() {
            BookingStrategies strategies = new BookingStrategies(List.of(new InstantBookingStrategy()));

            assertThat(strategies.forType(BookingType.INSTANT)).isInstanceOf(InstantBookingStrategy.class);
            assertThatThrownBy(() -> strategies.forType(BookingType.RECURRING)).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> new BookingStrategies(List.of(new InstantBookingStrategy(), new InstantBookingStrategy())))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
