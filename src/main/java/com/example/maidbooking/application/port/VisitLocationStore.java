package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.change.VisitLocation;
import java.util.List;
import java.util.Optional;

/** The latest point of each professional on their way to a visit, one per visit (occurrence). */
public interface VisitLocationStore {

    /** Replaces the visit's point. */
    void save(VisitLocation location);

    Optional<VisitLocation> find(String occurrenceId);

    List<VisitLocation> ofBooking(String bookingId);

    /** Every point kept now, for the sweep. */
    List<VisitLocation> all();

    void delete(String occurrenceId);
}
