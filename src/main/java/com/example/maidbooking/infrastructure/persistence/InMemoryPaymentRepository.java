package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryPaymentRepository implements PaymentRepository {

    private final Map<String, PaymentRecord> payments = new ConcurrentHashMap<>();

    @Override
    public PaymentRecord save(PaymentRecord payment) {
        payments.put(payment.id(), payment);
        return payment;
    }

    @Override
    public Optional<PaymentRecord> findById(String id) {
        return Optional.ofNullable(id == null ? null : payments.get(id));
    }

    @Override
    public Optional<PaymentRecord> findSucceededByOccurrenceId(String occurrenceId) {
        return payments.values().stream()
                .filter(p -> p.occurrenceId().equals(occurrenceId) && p.status() == PaymentStatus.SUCCEEDED)
                .findFirst();
    }

    @Override
    public List<PaymentRecord> findByBookingId(String bookingId) {
        return payments.values().stream()
                .filter(p -> p.bookingId().equals(bookingId))
                .sorted(Comparator.comparing(PaymentRecord::createdAt))
                .toList();
    }
}
