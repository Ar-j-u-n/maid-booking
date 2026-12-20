package com.example.maidbooking.infrastructure.seed;

import com.example.maidbooking.application.port.CouponRepository;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.promo.Coupon;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Adds the {@link DemoMaids} (Bengaluru, seven more cities, and two applicants) at startup when
 * {@code demo-data.seed} is true. Never replaces a professional already there, so restarts and older databases
 * only gain the ones they are missing. A demo professional stored before they had a skill the demo data now gives
 * them (laundry, babysitting, elder care) gains it, at the demo rate; nothing else about them changes.
 */
@Component
@ConditionalOnProperty(name = "demo-data.seed", havingValue = "true")
class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    private final MaidRepository maids;
    private final CouponRepository coupons;
    private final Clock clock;

    DemoDataSeeder(MaidRepository maids, CouponRepository coupons, Clock clock) {
        this.maids = maids;
        this.coupons = coupons;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        int added = 0;
        int upgraded = 0;
        for (Maid maid : Stream.of(DemoMaids.all(), DemoMaids.otherCities(), DemoMaids.applicants())
                .flatMap(List::stream).toList()) {
            Optional<Maid> stored = maids.findById(maid.id());
            if (stored.isEmpty()) {
                maids.save(maid);
                added++;
            } else if (stored.get().status() != PartnerStatus.DELETED
                    && !stored.get().skills().containsAll(maid.skills())) {
                maids.save(withNewSkills(stored.get(), maid));
                upgraded++;
            }
        }
        int newCoupons = 0;
        for (Coupon coupon : demoCoupons(clock.instant())) {
            if (coupons.findByCode(coupon.code()).isEmpty()) {
                coupons.save(coupon);
                newCoupons++;
            }
        }
        log.info("Demo data: added {} professionals, gave {} new skills, added {} coupons "
                + "(set demo-data.seed=false to start empty)", added, upgraded, newCoupons);
    }

    /** Two coupons to try at checkout; an admin can change or switch them off in the portal. */
    static List<Coupon> demoCoupons(Instant now) {
        return List.of(
                new Coupon("WELCOME50", "50% off your first visit", "For your first booking with us.",
                        Coupon.Kind.PERCENT, 50, 150, 0, null, null, true, 1, true, now, "system"),
                new Coupon("CLEAN100", "₹100 off services of ₹499 or more", "Any visit, up to three times.",
                        Coupon.Kind.FLAT, 100, null, 499, null, null, false, 3, true, now.plusMillis(1), "system"));
    }

    private static Maid withNewSkills(Maid stored, Maid seed) {
        Set<Skill> skills = EnumSet.copyOf(stored.skills());
        Map<Skill, BigDecimal> rates = new EnumMap<>(Skill.class);
        rates.putAll(stored.pricing().serviceRates());
        for (Skill skill : seed.skills()) {
            if (skills.add(skill)) {
                rates.put(skill, seed.pricing().rateFor(skill));
            }
        }
        return stored.withSchedule(stored.availability(), skills,
                new Pricing(stored.pricing().hourlyRate(), rates));
    }
}
