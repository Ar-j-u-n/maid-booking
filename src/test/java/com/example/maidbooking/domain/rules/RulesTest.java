package com.example.maidbooking.domain.rules;

import static com.example.maidbooking.support.Fixtures.IST;
import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.BookingOccurrence;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.partner.Commission;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The starting rules (version 1) and what each rule type accepts. */
class RulesTest {

    private final RuleSet rules = RuleSet.standard();
    private final PricingRules pricing = rules.pricing();
    private final Pricing threeHundred = Pricing.perHour("300");

    private PriceBreakdown price(String from, String to, String tip) {
        return pricing.price(threeHundred, Skill.CLEANING, slot(from, to), IST, tip == null ? null : new BigDecimal(tip));
    }

    @Test
    void aVisitCostsTheRateForItsLengthWithGstInside() {
        PriceBreakdown monday = price("2027-01-04T10:00", "2027-01-04T11:00", null);
        assertThat(monday.visit()).isEqualByComparingTo("300.00");
        assertThat(monday.surcharge()).isZero();
        assertThat(monday.total()).isEqualByComparingTo("300.00");
        assertThat(monday.gstIncluded()).isEqualByComparingTo("14.29"); // 300 × 5 / 105: inside, not on top

        assertThat(price("2027-01-04T10:00", "2027-01-04T11:30", null).total()).isEqualByComparingTo("450.00");
    }

    @Test
    void weekendMorningsCostMoreAndTipsAreAddedOutsideGst() {
        PriceBreakdown saturday = price("2027-01-09T09:00", "2027-01-09T10:00", "30");

        assertThat(saturday.surcharge()).isEqualByComparingTo("20.00");
        assertThat(saturday.surchargeLabel()).isEqualTo("Weekend morning");
        assertThat(saturday.tip()).isEqualByComparingTo("30.00");
        assertThat(saturday.total()).isEqualByComparingTo("350.00");
        assertThat(saturday.gstIncluded()).isEqualByComparingTo("15.24"); // on 320: the tip isn't taxed
        assertThat(price("2027-01-09T11:00", "2027-01-09T12:00", null).surcharge()).isZero(); // window ends at 11
        assertThat(price("2027-01-04T09:00", "2027-01-04T10:00", null).surcharge()).isZero(); // a Monday
    }

    @Test
    void surchargesDontStackTheLargestApplies() {
        PricingRules busy = new PricingRules(List.of(60), 5, List.of(
                new Surcharge("Morning", Set.of(), LocalTime.of(7, 0), LocalTime.of(10, 0), BigDecimal.TEN),
                new Surcharge("Saturday", Set.of(DayOfWeek.SATURDAY), LocalTime.of(0, 0), LocalTime.of(23, 0),
                        BigDecimal.valueOf(25))), List.of(), 100);

        assertThat(busy.surchargeFor(ist("2027-01-09T08:00"), IST)).map(Surcharge::label).contains("Saturday");
        assertThat(busy.surchargeFor(ist("2027-01-04T08:00"), IST)).map(Surcharge::label).contains("Morning");
        assertThat(busy.surchargeFor(ist("2027-01-04T12:00"), IST)).isEmpty();
    }

    @Test
    void lengthsAndTipsAreChecked() {
        pricing.checkDuration(Duration.ofMinutes(90));
        assertThatThrownBy(() -> pricing.checkDuration(Duration.ofMinutes(45))).isInstanceOf(ValidationException.class);
        assertThat(pricing.checkTip(null)).isZero();
        assertThat(pricing.checkTip(new BigDecimal("50"))).isEqualByComparingTo("50.00");
        for (String bad : List.of("-1", "10.50", "501")) {
            assertThatThrownBy(() -> pricing.checkTip(new BigDecimal(bad))).isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void theBoostIsWholeRupeesUpToAThousandAndZeroTurnsItOff() {
        assertThat(pricing.boost()).isEqualByComparingTo("100");
        assertThat(pricing.boostsOn()).isTrue();
        PricingRules off = new PricingRules(List.of(60), 5, List.of(), List.of(), 500, null, BigDecimal.ZERO);
        assertThat(off.boostsOn()).isFalse();
        for (String bad : List.of("-1", "10.50", "1001")) {
            assertThatThrownBy(() -> new PricingRules(List.of(60), 5, List.of(), List.of(), 500, null,
                    new BigDecimal(bad))).isInstanceOf(ValidationException.class);
        }
    }

    @Test
    void refundsFollowTheTiersAndTipsAlwaysComeBack() {
        CancellationRules cancellation = rules.cancellation();
        BookingOccurrence visit = BookingOccurrence.pending(slot("2027-01-05T10:00", "2027-01-05T11:00"),
                new BigDecimal("330.00"), BigDecimal.ZERO, new BigDecimal("30.00"));
        BigDecimal paid = new BigDecimal("330.00");

        assertThat(cancellation.evaluate(visit, paid, ist("2027-01-04T10:00")).refundAmount()).isEqualByComparingTo("330.00");
        assertThat(cancellation.evaluate(visit, paid, ist("2027-01-05T05:00")).refundAmount()).isEqualByComparingTo("180.00");
        assertThat(cancellation.evaluate(visit, paid, ist("2027-01-05T09:00")).refundAmount()).isEqualByComparingTo("30.00");

        assertThat(cancellation.schedule(ist("2027-01-05T10:00"), paid, new BigDecimal("30.00"))).containsExactly(
                new RefundStep(ist("2027-01-04T10:00"), 100, new BigDecimal("330.00")),
                new RefundStep(ist("2027-01-05T08:00"), 50, new BigDecimal("180.00")));
        assertThat(cancellation.summary()).isEqualTo("Full refund up to 24 hours before the visit, 50% refund up to "
                + "2 hours before the visit, then no refund. Tips and boosts are always refunded.");
    }

    @Test
    void lessNoticeCantRefundMore() {
        assertThatThrownBy(() -> new CancellationRules(List.of(new RefundTier(6, 50), new RefundTier(3, 100))))
                .isInstanceOf(ValidationException.class).hasMessageContaining("Less notice");
        assertThatThrownBy(() -> new RefundTier(2, 150)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> new SlotRules(LocalTime.of(7, 0), LocalTime.of(21, 0), 45, 30, 7, 30))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void tipsAreNeverCommissioned() {
        Commission twenty = rules.partner().commission();

        assertThat(twenty.payout(new BigDecimal("330"), BigDecimal.ZERO, new BigDecimal("30")))
                .isEqualByComparingTo("270.00"); // 300 × 80% + 30
        assertThat(twenty.payout(new BigDecimal("330"), new BigDecimal("180"), new BigDecimal("30")))
                .isEqualByComparingTo("120.00"); // the refund took the tip back first: 150 kept × 80%
    }
}
