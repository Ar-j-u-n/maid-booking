package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.partner.WorkSchedule;
import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.NotFoundException;

/** The professional's own account: signing in to the partner app by mobile, and setting her hours and prices. */
public final class PartnerService {

    private final MaidRepository maids;
    private final MaidLockManager locks;

    public PartnerService(MaidRepository maids, MaidLockManager locks) {
        this.maids = maids;
        this.locks = locks;
    }

    /** The professional with this mobile number (any common Indian format); 404 if none. */
    public Maid signIn(String mobile) {
        String digits = MobileNumbers.normalize(mobile, "mobile");
        return maids.findAll().stream()
                .filter(maid -> maid.hasMobile(digits))
                .filter(maid -> maid.status() != PartnerStatus.DELETED)
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Partner with mobile", digits));
    }

    /**
     * Replaces her working hours, services and prices. Bookings she already has stay as they are, at the
     * price they were booked for.
     */
    public Maid updateSchedule(String maidId, WorkSchedule schedule) {
        return locks.withLock(maidId, () -> {
            Maid maid = maids.findById(maidId).orElseThrow(() -> new NotFoundException("Maid", maidId));
            return maids.save(schedule.applyTo(maid));
        });
    }
}
