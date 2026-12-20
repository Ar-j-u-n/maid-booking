package com.example.maidbooking.domain.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaymentMethodStrategyTest {

    private final PaymentMethodStrategies strategies = new PaymentMethodStrategies(
            List.of(new CardPaymentStrategy(), new UpiPaymentStrategy(), new WalletPaymentStrategy()));
    private final IdempotencyKey key = new IdempotencyKey("k-1");
    private final BigDecimal amount = new BigDecimal("600.00");

    @Test
    void dispatchesEachMethodToItsOwnStrategy() {
        assertThat(strategies.forMethod(PaymentMethod.CARD)).isInstanceOf(CardPaymentStrategy.class);
        assertThat(strategies.forMethod(PaymentMethod.UPI)).isInstanceOf(UpiPaymentStrategy.class);
        assertThat(strategies.forMethod(PaymentMethod.WALLET)).isInstanceOf(WalletPaymentStrategy.class);
    }

    @Test
    void eachStrategyBuildsAChargeFromItsOwnDetails() {
        ChargeRequest card = strategies.forMethod(PaymentMethod.CARD)
                .prepareCharge(PaymentDetails.of("cardToken", "tok_visa_4242"), amount, key);
        ChargeRequest upi = strategies.forMethod(PaymentMethod.UPI)
                .prepareCharge(PaymentDetails.of("vpa", "Asha@OKBank"), amount, key);
        ChargeRequest wallet = strategies.forMethod(PaymentMethod.WALLET)
                .prepareCharge(PaymentDetails.of("walletId", "paytm-123"), amount, key);

        assertThat(card).isEqualTo(new ChargeRequest(key, PaymentMethod.CARD, amount, "tok_visa_4242"));
        assertThat(upi.instrument()).isEqualTo("asha@okbank");
        assertThat(wallet.instrument()).isEqualTo("wallet:paytm-123");
    }

    @Test
    void eachStrategyRejectsDetailsItCannotUse() {
        PaymentMethodStrategy card = strategies.forMethod(PaymentMethod.CARD);
        PaymentMethodStrategy upi = strategies.forMethod(PaymentMethod.UPI);
        PaymentMethodStrategy wallet = strategies.forMethod(PaymentMethod.WALLET);

        assertThatThrownBy(() -> card.prepareCharge(PaymentDetails.of("cardNumber", "4242424242424242"), amount, key))
                .isInstanceOf(ValidationException.class).hasMessageContaining("Raw card numbers");
        assertThatThrownBy(() -> card.prepareCharge(PaymentDetails.of("cardToken", "4242"), amount, key))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> upi.prepareCharge(PaymentDetails.of("vpa", "not-a-vpa"), amount, key))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> wallet.prepareCharge(new PaymentDetails(Map.of()), amount, key))
                .isInstanceOf(ValidationException.class).hasMessageContaining("details.walletId");
    }

    @Test
    void registryRejectsDuplicatesAndUnsupportedMethods() {
        PaymentMethodStrategies upiOnly = new PaymentMethodStrategies(List.of(new UpiPaymentStrategy()));

        assertThatThrownBy(() -> upiOnly.forMethod(PaymentMethod.CARD)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> new PaymentMethodStrategies(List.of(new UpiPaymentStrategy(), new UpiPaymentStrategy())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void idempotencyKeyMustBePresentAndShort() {
        assertThatThrownBy(() -> new IdempotencyKey(" ")).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> new IdempotencyKey("x".repeat(129))).isInstanceOf(ValidationException.class);
    }
}
