package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;

/** Picks the strategy for a booking type. */
public final class BookingStrategies {

    private final Map<BookingType, BookingStrategy> byType = new EnumMap<>(BookingType.class);

    public BookingStrategies(Collection<? extends BookingStrategy> strategies) {
        for (BookingStrategy strategy : strategies) {
            if (byType.putIfAbsent(strategy.type(), strategy) != null) {
                throw new IllegalArgumentException("Two strategies registered for " + strategy.type());
            }
        }
    }

    public BookingStrategy forType(BookingType type) {
        BookingStrategy strategy = byType.get(type);
        if (strategy == null) {
            throw new ValidationException("Booking type " + type + " is not supported");
        }
        return strategy;
    }
}
