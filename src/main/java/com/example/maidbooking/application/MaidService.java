package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import java.util.Comparator;
import java.util.List;

public final class MaidService {

    private final MaidRepository maids;
    private final AvailabilityService availability;

    public MaidService(MaidRepository maids, AvailabilityService availability) {
        this.maids = maids;
        this.availability = availability;
    }

    /** A mobile number already used by another professional is a 409 MOBILE_TAKEN (it is her partner-app login). */
    public Maid onboard(OnboardMaidCommand command) {
        String mobile = command.profile() == null ? null : command.profile().mobile();
        if (mobile != null && maids.findAll().stream().anyMatch(other -> other.hasMobile(mobile))) {
            throw new ConflictException("Another professional already uses mobile " + mobile, "MOBILE_TAKEN");
        }
        Maid maid = Maid.onboard(command.name(), command.locality(), command.skills(), command.pricing(),
                command.gender(), command.rating(), command.availability(), command.zone(), command.profile());
        return maids.save(maid);
    }

    public Maid get(String maidId) {
        return maids.findById(maidId).orElseThrow(() -> new NotFoundException("Maid", maidId));
    }

    /** Every listed (approved) professional, by name. */
    public List<Maid> list() {
        return maids.findAll().stream()
                .filter(Maid::isListed)
                .sorted(Comparator.comparing(Maid::name, String.CASE_INSENSITIVE_ORDER).thenComparing(Maid::id))
                .toList();
    }

    public boolean isAvailable(String maidId, TimeSlot slot) {
        return availability.isAvailable(get(maidId), slot);
    }
}
