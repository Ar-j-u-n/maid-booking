package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.change.Extension;
import com.example.maidbooking.domain.change.Recovery;
import com.example.maidbooking.domain.change.Reschedule;
import com.example.maidbooking.domain.change.VisitProgress;
import java.util.List;
import java.util.Optional;

/**
 * What happens to a booking after it is made, kept beside it rather than in it: the professional's way to the door,
 * requests for more time, moves to another time, and visits we couldn't serve awaiting the customer's choice.
 * Saving replaces a record with the same id (the occurrence id for progress).
 */
public interface BookingChangeStore {

    VisitProgress save(VisitProgress progress);

    Optional<VisitProgress> progress(String occurrenceId);

    List<VisitProgress> progressOf(String bookingId);

    Extension save(Extension extension);

    Optional<Extension> extension(String id);

    /** Oldest first. */
    List<Extension> extensionsOf(String bookingId);

    /** Every pending request, oldest first: for lapsing the unanswered ones. */
    List<Extension> pendingExtensions();

    Reschedule save(Reschedule reschedule);

    /** Oldest first. */
    List<Reschedule> reschedulesOf(String bookingId);

    Recovery save(Recovery recovery);

    Optional<Recovery> recovery(String id);

    /** Oldest first. */
    List<Recovery> recoveriesOf(String bookingId);

    /** Every recovery still waiting for the customer, oldest first. */
    List<Recovery> openRecoveries();
}
