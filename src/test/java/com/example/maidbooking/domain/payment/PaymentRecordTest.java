package com.example.maidbooking.domain.payment;

import static com.example.maidbooking.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PaymentRecordTest {

    private final IdempotencyKey key = new IdempotencyKey("k");
    private final PaymentRecord paid = PaymentRecord.succeeded("b", "o", PaymentMethod.UPI,
            new BigDecimal("600.00"), "ref", key, NOW);

    @Test
    void refundsOnceOnly() {
        PaymentRecord refunded = paid.refund(new BigDecimal("300.00"), NOW);

        assertThat(refunded.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(refunded.refundedAmount()).isEqualByComparingTo("300.00");
        assertThatThrownBy(() -> refunded.refund(new BigDecimal("300.00"), NOW))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void failedPaymentCannotBeRefunded() {
        PaymentRecord failed = PaymentRecord.failed("b", "o", PaymentMethod.UPI, new BigDecimal("600.00"),
                "declined", key, NOW);

        assertThatThrownBy(() -> failed.refund(new BigDecimal("1.00"), NOW))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void refundMustBePositiveAndNotMoreThanWasPaid() {
        assertThatThrownBy(() -> paid.refund(new BigDecimal("600.01"), NOW)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> paid.refund(BigDecimal.ZERO, NOW)).isInstanceOf(ValidationException.class);
    }
}
