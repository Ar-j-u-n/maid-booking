package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.payment.PaymentRecord;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository {

    PaymentRecord save(PaymentRecord payment);

    Optional<PaymentRecord> findById(String id);

    /** The successful, not yet refunded payment for an occurrence, if any. */
    Optional<PaymentRecord> findSucceededByOccurrenceId(String occurrenceId);

    List<PaymentRecord> findByBookingId(String bookingId);
}
