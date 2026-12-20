package com.example.maidbooking.support;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Test data. Dates are in January 2027, local time Asia/Kolkata:
 * Mon 4 Jan is "today", Tue 5 Jan is the usual booking day, Sun 10 Jan is a day off.
 */
public final class Fixtures {

    public static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** Monday 4 Jan 2027, 09:00 IST. */
    public static final Instant NOW = ist("2027-01-04T09:00");

    private Fixtures() {
    }

    public static Instant ist(String localDateTime) {
        return LocalDateTime.parse(localDateTime).atZone(IST).toInstant();
    }

    public static TimeSlot slot(String from, String to) {
        return TimeSlot.of(ist(from), ist(to));
    }

    public static AvailabilityWindow mondayToSaturday(String from, String to) {
        return new AvailabilityWindow.Weekly(EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY),
                LocalTime.parse(from), LocalTime.parse(to));
    }

    public static MaidBuilder maid() {
        return new MaidBuilder();
    }

    /** Defaults: Asha, Indiranagar, CLEANING + COOKING, 300/h, female, 4.5, Mon-Sat 08:00-20:00 IST. */
    public static final class MaidBuilder {
        private String name = "Asha";
        private String locality = "Indiranagar";
        private Set<Skill> skills = EnumSet.of(Skill.CLEANING, Skill.COOKING);
        private String rate = "300";
        private Gender gender = Gender.FEMALE;
        private double rating = 4.5;
        private final List<AvailabilityWindow> windows = new ArrayList<>(List.of(mondayToSaturday("08:00", "20:00")));
        private boolean openToBoosts;

        public MaidBuilder name(String value) { name = value; return this; }
        public MaidBuilder locality(String value) { locality = value; return this; }
        public MaidBuilder skills(Skill first, Skill... rest) { skills = EnumSet.of(first, rest); return this; }
        public MaidBuilder rate(String value) { rate = value; return this; }
        public MaidBuilder gender(Gender value) { gender = value; return this; }
        public MaidBuilder rating(double value) { rating = value; return this; }
        public MaidBuilder onlyWindow(AvailabilityWindow window) { windows.clear(); windows.add(window); return this; }
        public MaidBuilder plusWindow(AvailabilityWindow window) { windows.add(window); return this; }
        public MaidBuilder openToBoosts() { openToBoosts = true; return this; }

        public Maid build() {
            Maid maid = Maid.onboard(name, locality, skills, Pricing.perHour(rate), gender, rating, windows, IST);
            return openToBoosts ? maid.withSchedule(maid.availability(), maid.skills(), maid.pricing(), true) : maid;
        }
    }
}
