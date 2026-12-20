package com.example.maidbooking.domain.maid;

import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class TimeSlotTest {

    @Test
    void backToBackSlotsDoNotOverlapBecauseIntervalsAreHalfOpen() {
        TimeSlot morning = slot("2027-01-05T10:00", "2027-01-05T11:00");
        TimeSlot next = slot("2027-01-05T11:00", "2027-01-05T12:00");

        assertThat(morning.overlaps(next)).isFalse();
        assertThat(next.overlaps(morning)).isFalse();
    }

    @Test
    void partialOverlapIsDetectedFromEitherSide() {
        TimeSlot a = slot("2027-01-05T10:00", "2027-01-05T12:00");
        TimeSlot b = slot("2027-01-05T11:59", "2027-01-05T13:00");

        assertThat(a.overlaps(b)).isTrue();
        assertThat(b.overlaps(a)).isTrue();
    }

    @Test
    void identicalAndNestedSlotsOverlap() {
        TimeSlot outer = slot("2027-01-05T10:00", "2027-01-05T14:00");
        TimeSlot inner = slot("2027-01-05T11:00", "2027-01-05T12:00");

        assertThat(outer.overlaps(outer)).isTrue();
        assertThat(outer.overlaps(inner)).isTrue();
        assertThat(inner.overlaps(outer)).isTrue();
    }

    @Test
    void containsIncludesTheStartAndTheEndBoundary() {
        TimeSlot window = slot("2027-01-05T10:00", "2027-01-05T12:00");

        assertThat(window.contains(window)).isTrue();
        assertThat(window.contains(slot("2027-01-05T10:00", "2027-01-05T11:00"))).isTrue();
        assertThat(window.contains(slot("2027-01-05T11:00", "2027-01-05T12:00"))).isTrue();
        assertThat(window.contains(slot("2027-01-05T11:00", "2027-01-05T12:01"))).isFalse();
        assertThat(window.contains(slot("2027-01-05T09:59", "2027-01-05T11:00"))).isFalse();
    }

    @Test
    void endMustBeAfterStart() {
        assertThatThrownBy(() -> TimeSlot.of(ist("2027-01-05T10:00"), ist("2027-01-05T10:00")))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> TimeSlot.of(ist("2027-01-05T10:00"), ist("2027-01-05T09:00")))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("must be after start");
        assertThatThrownBy(() -> TimeSlot.starting(ist("2027-01-05T10:00"), Duration.ZERO))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void startingBuildsTheSlotFromADuration() {
        TimeSlot slot = TimeSlot.starting(ist("2027-01-05T10:00"), Duration.ofMinutes(90));

        assertThat(slot.end()).isEqualTo(ist("2027-01-05T11:30"));
        assertThat(slot.duration()).isEqualTo(Duration.ofMinutes(90));
    }
}
