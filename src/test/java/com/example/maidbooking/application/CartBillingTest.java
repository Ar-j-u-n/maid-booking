package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.booking.Discount;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.rules.PricingRules;
import com.example.maidbooking.domain.rules.Surcharge;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.Fixtures;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The bill for one visit, on its own: the same sum the quote shows and checkout charges. */
class CartBillingTest {

    private static final PricingRules PRICING = new PricingRules(List.of(60), 18, List.of(
            new Surcharge("Evening rush", Set.of(), LocalTime.of(17, 0), LocalTime.of(21, 0), new BigDecimal("50"))),
            List.of(50, 100), 500);

    private final CartBilling billing = new CartBilling(Fixtures.IST);

    /** Two tasks: ₹400 (MRP ₹500) and ₹200 (MRP ₹250). Billing reads only the prices. */
    private static Cart cart() {
        return new Cart(Cities.byId("bengaluru").orElseThrow(), List.of(
                new Cart.Priced(null, 60, new BigDecimal("400.00"), new BigDecimal("500.00")),
                new Cart.Priced(null, 30, new BigDecimal("200.00"), new BigDecimal("250.00"))),
                90, Set.of(Skill.CLEANING));
    }

    @Test
    void servicesPlusTheFeeThenGstOnBoth() {
        CartBilling.Bill bill = billing.bill(cart(), null, null, false, PRICING, null);

        assertThat(bill.itemTotal()).isEqualByComparingTo("600.00");
        assertThat(bill.mrpTotal()).isEqualByComparingTo("750.00");
        assertThat(bill.fee()).isEqualByComparingTo("5.00");
        assertThat(bill.surcharge()).isEmpty(); // no start yet: no busy-time surcharge
        assertThat(bill.gst()).isEqualByComparingTo("108.90");
        assertThat(bill.total()).isEqualByComparingTo("713.90");
        assertThat(bill.discountRecord()).isNull();
    }

    @Test
    void aStartInABusyWindowAddsTheSurchargeBeforeGst() {
        CartBilling.Bill bill = billing.bill(cart(), Fixtures.ist("2027-01-04T18:00"), null, false, PRICING, null);

        assertThat(bill.surchargeAmount()).isEqualByComparingTo("50.00");
        assertThat(bill.gst()).isEqualByComparingTo("117.90");
        assertThat(bill.total()).isEqualByComparingTo("772.90");
    }

    @Test
    void theTipAndTheBoostGoOnTopWithoutGst() {
        CartBilling.Bill bill = billing.bill(cart(), null, new BigDecimal("50"), true, PRICING, null);

        assertThat(bill.boost()).isEqualByComparingTo("100.00");
        assertThat(bill.tip()).isEqualByComparingTo("50.00");
        assertThat(bill.gst()).isEqualByComparingTo("108.90");
        assertThat(bill.total()).isEqualByComparingTo("863.90");
        assertThatThrownBy(() -> billing.bill(cart(), null, new BigDecimal("10.50"), false, PRICING, null))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void anOfferComesOffTheServicesBeforeGstButNeverMakesTheVisitFree() {
        CartBilling.Offer coupon = new CartBilling.Offer(Discount.Kind.COUPON, "SAVE100", "SAVE100", new BigDecimal("100"));
        CartBilling.Bill bill = billing.bill(cart(), null, null, false, PRICING, coupon);

        assertThat(bill.off()).isEqualByComparingTo("100.00");
        assertThat(bill.gst()).isEqualByComparingTo("90.90");
        assertThat(bill.total()).isEqualByComparingTo("595.90");
        assertThat(bill.discount()).isEqualByComparingTo("118.00"); // ₹100 and the GST on it
        assertThat(bill.discountRecord()).isEqualTo(new Discount(Discount.Kind.COUPON, "SAVE100", "SAVE100",
                bill.discount()));

        CartBilling.Offer pass = new CartBilling.Offer(Discount.Kind.PASS, "pass-1", "Pass", new BigDecimal("10000"));
        CartBilling.Bill covered = billing.bill(cart(), null, null, false, PRICING, pass);
        assertThat(covered.off()).isEqualByComparingTo("600.00"); // at most the services
        assertThat(covered.total()).isEqualByComparingTo("5.90"); // the fee and its GST are still paid
    }
}
