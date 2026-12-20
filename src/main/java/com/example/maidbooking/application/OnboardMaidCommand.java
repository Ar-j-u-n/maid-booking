package com.example.maidbooking.application;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

public record OnboardMaidCommand(
        String name,
        String locality,
        Set<Skill> skills,
        Pricing pricing,
        Gender gender,
        double rating,
        List<AvailabilityWindow> availability,
        ZoneId zone,
        MaidProfile profile) {
}
