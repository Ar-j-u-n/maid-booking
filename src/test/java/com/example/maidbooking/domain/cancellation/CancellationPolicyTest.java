package com.example.maidbooking.domain.cancellation;

import com.example.maidbooking.domain.rules.RuleSet;
import static com.example.maidbooking.support.Fixtures.ist;
import static com.example.maidbooking.support.Fixtures.slot;
import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.booking.BookingOccurrence;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CancellationPolicyTest {

    /** The starting rules: 24 h → full, 2 h → 50%, less → none. */
    private final CancellationPolicy policy = RuleSet.standard().cancellation();
    private final BookingOccurrence visit =
            BookingOccurrence.pending(slot("2027-01-05T10:00", "2027-01-05T12:00"), new BigDecimal("600.00"));
    private final BigDecimal paid = new BigDecimal("600.00");

    @Test
    void fullRefundWithAtLeast24HoursNotice() {
        RefundResult exactly24h = policy.evaluate(visit, paid, ist("2027-01-04T10:00"));

        assertThat(exactly24h.refundAmount()).isEqualByComparingTo("600.00");
        assertThat(exactly24h.rule()).isEqualTo("FULL_REFUND");
    }

    @Test
    void halfRefundBetween2And24HoursNotice() {
        assertThat(policy.evaluate(visit, paid, ist("2027-01-04T10:01")).refundAmount()).isEqualByComparingTo("300.00");
        assertThat(policy.evaluate(visit, paid, ist("2027-01-05T08:00")).refundAmount()).isEqualByComparingTo("300.00");
    }

    @Test
    void noRefundWithLessThan2HoursNoticeOrOnceStarted() {
        assertThat(policy.evaluate(visit, paid, ist("2027-01-05T08:01")).refundAmount()).isZero();
        assertThat(policy.evaluate(visit, paid, ist("2027-01-05T11:00")).refundAmount()).isZero();
    }

    @Test
    void nothingPaidMeansNothingRefunded() {
        assertThat(policy.evaluate(visit, BigDecimal.ZERO, ist("2027-01-01T10:00")))
                .isEqualTo(RefundResult.notPaid(visit.id()));
    }

    @Test
    void policiesArePluggable() {
        CancellationPolicy generous = new FullRefundCancellationPolicy();

        assertThat(generous.evaluate(visit, paid, ist("2027-01-05T11:00")).refundAmount()).isEqualByComparingTo("600.00");
    }
}
