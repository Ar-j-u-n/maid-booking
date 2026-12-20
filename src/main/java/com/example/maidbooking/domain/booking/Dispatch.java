package com.example.maidbooking.domain.booking;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Who has been asked to do a booking, so it can be handed on when a professional can't do it.
 *
 * @param askedAt    when the current professional was asked; null means when the booking was first paid
 * @param passedOver the professionals who declined it, gave it up or didn't answer in time, oldest first. The
 *                   booking is never offered to them again.
 */
public record Dispatch(Instant askedAt, List<String> passedOver) {

    public static final Dispatch NONE = new Dispatch(null, List.of());

    public Dispatch {
        passedOver = passedOver == null ? List.of() : List.copyOf(passedOver);
    }

    /** {@code maidId} is off the booking; whoever has it now was asked at {@code now}. */
    public Dispatch passOver(String maidId, Instant now) {
        List<String> next = new ArrayList<>(passedOver);
        next.remove(maidId);
        next.add(maidId);
        return new Dispatch(now, next);
    }

    public boolean passedOver(String maidId) {
        return passedOver.contains(maidId);
    }

    /** The professional who had the booking before the current one, if it was handed on. */
    public Optional<String> previous() {
        return passedOver.isEmpty() ? Optional.empty() : Optional.of(passedOver.get(passedOver.size() - 1));
    }
}
