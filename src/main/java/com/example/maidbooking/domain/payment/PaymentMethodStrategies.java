package com.example.maidbooking.domain.payment;

import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/** Dispatches a payment to the strategy for its method. */
public final class PaymentMethodStrategies {

    private final Map<PaymentMethod, PaymentMethodStrategy> byMethod = new EnumMap<>(PaymentMethod.class);

    public PaymentMethodStrategies(Collection<? extends PaymentMethodStrategy> strategies) {
        for (PaymentMethodStrategy strategy : strategies) {
            if (byMethod.putIfAbsent(strategy.method(), strategy) != null) {
                throw new IllegalArgumentException("Two strategies registered for " + strategy.method());
            }
        }
    }

    public PaymentMethodStrategy forMethod(PaymentMethod method) {
        PaymentMethodStrategy strategy = byMethod.get(method);
        if (strategy == null) {
            throw new ValidationException("Payment method " + method + " is not supported");
        }
        return strategy;
    }
}
