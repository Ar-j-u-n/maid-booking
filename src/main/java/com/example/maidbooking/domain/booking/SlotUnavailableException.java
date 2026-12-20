package com.example.maidbooking.domain.booking;

import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ConflictException;
import java.util.List;

/**
 * The professional is not working or already booked for one or more of the requested slots. The message names them
 * in words (their name), never by their internal id; the slots themselves are in {@link #slots()}.
 */
public class SlotUnavailableException extends ConflictException {

    private final String maidId;
    private final List<TimeSlot> slots;

    public SlotUnavailableException(String maidId, List<TimeSlot> slots) {
        this(maidId, null, slots);
    }

    /** {@code name}: the professional's name as customers see it; null says "This professional". */
    public SlotUnavailableException(String maidId, String name, List<TimeSlot> slots) {
        super(message(name, slots), "SLOT_UNAVAILABLE");
        this.maidId = maidId;
        this.slots = List.copyOf(slots);
    }

    public String maidId() {
        return maidId;
    }

    public List<TimeSlot> slots() {
        return slots;
    }

    private static String message(String name, List<TimeSlot> slots) {
        String who = name == null || name.isBlank() ? "This professional" : name.strip();
        return slots.size() == 1 ? who + " isn't free at that time"
                : who + " isn't free at " + slots.size() + " of the times asked for";
    }
}
