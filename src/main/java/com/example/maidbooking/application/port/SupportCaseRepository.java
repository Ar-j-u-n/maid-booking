package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.support.SupportCase;
import java.util.List;
import java.util.Optional;

/** Customers' reports about visits. Saving replaces a report with the same id. Lists are newest first. */
public interface SupportCaseRepository {

    SupportCase save(SupportCase supportCase);

    Optional<SupportCase> findById(String id);

    List<SupportCase> findByCustomer(String customerId);

    List<SupportCase> findByBooking(String bookingId);

    List<SupportCase> findAll();
}
