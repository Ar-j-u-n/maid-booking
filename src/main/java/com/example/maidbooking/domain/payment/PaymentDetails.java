package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ValidationException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Method-specific fields (cardToken, vpa, walletId...). Each {@link PaymentMethodStrategy} reads its own. */
public record PaymentDetails(Map<String, String> values) {

    public PaymentDetails {
        Map<String, String> copy = new HashMap<>(values == null ? Map.of() : values);
        copy.values().removeIf(Objects::isNull);
        values = Map.copyOf(copy);
    }

    public static PaymentDetails of(String key, String value) {
        return new PaymentDetails(Map.of(key, value));
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    public String require(String key) {
        String value = values.get(key);
        if (value == null || value.isBlank()) {
            throw new ValidationException("details." + key + " is required");
        }
        return value.trim();
    }
}
