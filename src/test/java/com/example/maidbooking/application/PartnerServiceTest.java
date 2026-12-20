package com.example.maidbooking.application;

import static com.example.maidbooking.support.Fixtures.maid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.partner.WorkSchedule;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.infrastructure.seed.DemoMaids;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.TestApp;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class PartnerServiceTest {

    private final TestApp app = new TestApp(); // now = Mon 4 Jan 2027 09:00 IST

    @Nested
    class SignIn {

        SignIn() {
            DemoMaids.all().forEach(app::add);
        }

        @Test
        void findsTheProfessionalByHerMobileInAnyFormat() {
            assertThat(app.partnerService.signIn("9000000001").id()).isEqualTo("pro-asha");
            assertThat(app.partnerService.signIn("+91 90000 00001").id()).isEqualTo("pro-asha");
            assertThat(app.partnerService.signIn("09000000009").id()).isEqualTo("pro-geetha");
        }

        @Test
        void unknownNumberIsNotFoundAndABadOneIsInvalid() {
            assertThatThrownBy(() -> app.partnerService.signIn("9876543210")).isInstanceOf(NotFoundException.class);
            assertThatThrownBy(() -> app.partnerService.signIn("12345")).isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> app.partnerService.signIn(null)).isInstanceOf(ValidationException.class);
        }

        @Test
        void onboardingWithAMobileAlreadyInUseIsRefused() {
            OnboardMaidCommand command = new OnboardMaidCommand("Asha Two", "Indiranagar", Set.of(Skill.CLEANING),
                    Pricing.perHour("300"), Gender.FEMALE, 4.5, List.of(Fixtures.mondayToSaturday("08:00", "20:00")),
                    Fixtures.IST, new MaidProfile("", List.of(), 0, 0, "+91 90000 00001"));

            assertThatThrownBy(() -> app.maidService.onboard(command)).isInstanceOf(ConflictException.class)
                    .satisfies(e -> assertThat(((ConflictException) e).code()).isEqualTo("MOBILE_TAKEN"));
        }
    }

    @Nested
    class Schedule {

        private final Maid asha = app.add(maid().build()); // CLEANING + COOKING, 300/h, Mon-Sat 08:00-20:00

        private WorkSchedule schedule(Set<DayOfWeek> days, String from, String to, Map<Skill, BigDecimal> prices) {
            return new WorkSchedule(days, LocalTime.parse(from), LocalTime.parse(to), prices);
        }

        @Test
        void newHoursServicesAndPricesReplaceTheOldOnes() {
            app.bookScheduled(asha, "2027-01-05T18:00", "2027-01-05T19:00");
            LocalDate tuesday = LocalDate.parse("2027-01-05");
            assertThat(app.daySlots.openSlots(asha.id(), Skill.CLEANING, tuesday).slots()).hasSize(11);

            Maid updated = app.partnerService.updateSchedule(asha.id(), schedule(
                    EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), "07:00", "09:30",
                    Map.of(Skill.CLEANING, new BigDecimal("449"), Skill.DISHWASHING, new BigDecimal("299"))));

            assertThat(updated.skills()).containsExactlyInAnyOrder(Skill.CLEANING, Skill.DISHWASHING);
            assertThat(updated.pricing().hourlyRate()).isEqualByComparingTo("299");
            assertThat(updated.pricing().rateFor(Skill.CLEANING)).isEqualByComparingTo("449");
            assertThat(updated.name()).isEqualTo(asha.name());
            assertThat(updated.availability()).containsExactly(new AvailabilityWindow.Weekly(
                    EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), LocalTime.of(7, 0), LocalTime.of(9, 30)));
            DaySlotService.DaySlots slots = app.daySlots.openSlots(asha.id(), Skill.CLEANING, tuesday);
            assertThat(slots.slots()).extracting(slot -> slot.start())
                    .containsExactly(Fixtures.ist("2027-01-05T07:00"), Fixtures.ist("2027-01-05T08:00"));
            assertThat(slots.price()).isEqualByComparingTo("449.00");
            assertThat(app.bookingService.list(null, asha.id())).hasSize(1); // existing booking kept
            assertThatThrownBy(() -> app.daySlots.openSlots(asha.id(), Skill.COOKING, tuesday))
                    .isInstanceOf(ValidationException.class);
        }

        @Test
        void badSchedulesAreRefused() {
            Map<Skill, BigDecimal> cleaning = Map.of(Skill.CLEANING, new BigDecimal("449"));
            Set<DayOfWeek> monday = Set.of(DayOfWeek.MONDAY);

            assertThatThrownBy(() -> schedule(Set.of(), "07:00", "21:00", cleaning))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("day");
            assertThatThrownBy(() -> schedule(monday, "21:00", "07:00", cleaning))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("before");
            assertThatThrownBy(() -> schedule(monday, "07:00", "07:00", cleaning))
                    .isInstanceOf(ValidationException.class);
            assertThatThrownBy(() -> schedule(monday, "07:15", "21:00", cleaning))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("half hour");
            assertThatThrownBy(() -> schedule(monday, "07:00", "21:00", Map.of()))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("service");
            assertThatThrownBy(() -> schedule(monday, "07:00", "21:00", Map.of(Skill.CLEANING, BigDecimal.ZERO)))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("more than 0");
            assertThat(schedule(monday, "07:30", "23:59", cleaning).to()).isEqualTo(LocalTime.of(23, 59));
        }

        @Test
        void unknownMaidIsNotFound() {
            WorkSchedule schedule = schedule(Set.of(DayOfWeek.MONDAY), "07:00", "21:00",
                    Map.of(Skill.CLEANING, BigDecimal.TEN));

            assertThatThrownBy(() -> app.partnerService.updateSchedule("nobody", schedule))
                    .isInstanceOf(NotFoundException.class);
        }
    }
}
