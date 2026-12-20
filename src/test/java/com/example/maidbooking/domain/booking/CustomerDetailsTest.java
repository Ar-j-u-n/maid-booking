package com.example.maidbooking.domain.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.shared.ValidationException;
import org.junit.jupiter.api.Test;

class CustomerDetailsTest {

    private static final String ADDRESS = "Flat 4B, 12th Main, Indiranagar";

    @Test
    void mobileIsStoredAsItsTenDigits() {
        assertThat(new CustomerDetails(" Priya ", "+91 98765 43210", ADDRESS).mobile()).isEqualTo("9876543210");
        assertThat(new CustomerDetails("Priya", "098765-43210", ADDRESS).mobile()).isEqualTo("9876543210");
        assertThat(new CustomerDetails(" Priya ", "9876543210", ADDRESS).name()).isEqualTo("Priya");
    }

    @Test
    void badDetailsNameTheField() {
        assertThatThrownBy(() -> new CustomerDetails("Priya", "5876543210", ADDRESS))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.mobile");
        assertThatThrownBy(() -> new CustomerDetails("Priya", "98765abc10", ADDRESS))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.mobile");
        assertThatThrownBy(() -> new CustomerDetails("P", "9876543210", ADDRESS))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.name");
        assertThatThrownBy(() -> new CustomerDetails("R2D2", "9876543210", ADDRESS))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.name");
        assertThatThrownBy(() -> new CustomerDetails("Priya", "9876543210", "Blr"))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.address");
    }

    @Test
    void theMapPointIsOptionalButWholeAndOnTheMap() {
        assertThat(new CustomerDetails("Priya", "9876543210", ADDRESS).lat()).isNull();
        assertThat(new CustomerDetails("Priya", "9876543210", ADDRESS, 12.97, 77.64).lng()).isEqualTo(77.64);
        assertThatThrownBy(() -> new CustomerDetails("Priya", "9876543210", ADDRESS, 12.97, null))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.lat");
        assertThatThrownBy(() -> new CustomerDetails("Priya", "9876543210", ADDRESS, 91.0, 77.64))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.lat");
        assertThatThrownBy(() -> new CustomerDetails("Priya", "9876543210", ADDRESS, 12.97, 181.0))
                .isInstanceOf(ValidationException.class).hasMessageContaining("customer.lng");
    }
}
