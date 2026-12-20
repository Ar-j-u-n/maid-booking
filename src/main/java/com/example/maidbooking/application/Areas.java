package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.shared.ValidationException;

/**
 * The area a professional works from: free text, 2 to 60 characters. When another professional in the same city
 * already works from it (case ignored), their spelling is used, so "indiranagar" joins "Indiranagar".
 */
final class Areas {

    static final int MIN = 2;
    static final int MAX = 60;

    private Areas() {
    }

    static String clean(MaidRepository maids, String cityId, String area, String exceptMaidId) {
        String trimmed = area == null ? "" : area.trim().replaceAll("\\s+", " ");
        if (trimmed.length() < MIN || trimmed.length() > MAX) {
            throw new ValidationException("locality: enter the area, " + MIN + " to " + MAX + " characters");
        }
        return maids.findAll().stream()
                .filter(m -> m.status() != PartnerStatus.DELETED)
                .filter(m -> !m.id().equals(exceptMaidId))
                .filter(m -> m.isIn(cityId))
                .map(Maid::locality)
                .filter(trimmed::equalsIgnoreCase)
                .findFirst()
                .orElse(trimmed);
    }
}
