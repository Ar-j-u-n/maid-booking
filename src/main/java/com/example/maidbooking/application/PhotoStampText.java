package com.example.maidbooking.application;

import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.photo.PhotoStamp;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The words stamped on a visit photo. It is evidence, so they are fixed English (never the apps' editable words), with
 * the date as India writes it and the time in India:
 *
 * <pre>
 * Before photo 20/12/2026 10:42 AM IST
 * 12.97160, 77.59460 ±15 m near Indiranagar, Bengaluru (simulated location) (2.3 km from the address)
 * samsung SM-S911B for Asha Rao (pro-asha), booking #AB12CD34
 * </pre>
 */
public final class PhotoStampText {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy h:mm a", Locale.ENGLISH);

    private PhotoStampText() {
    }

    /**
     * @param area         where the visit is, from the booking's address (null when unknown)
     * @param professional the professional's name and id
     * @param reference    the booking's short code the customer sees
     */
    public static List<String> lines(PhotoKind kind, PhotoStamp stamp, String area, String professional,
                                     String reference, ZoneId zone) {
        List<String> lines = new ArrayList<>();
        lines.add((kind == PhotoKind.BEFORE ? "Before photo " : "After photo ")
                + WHEN.format(stamp.takenAt().atZone(zone)) + " IST");
        StringBuilder where = new StringBuilder();
        if (stamp.located()) {
            where.append(String.format(Locale.ROOT, "%.5f, %.5f", stamp.lat(), stamp.lng()));
            if (stamp.accuracyMeters() != null) {
                where.append(" ±").append(Math.round(stamp.accuracyMeters())).append(" m");
            }
        } else {
            where.append("Location not shared");
        }
        if (area != null && !area.isBlank()) {
            where.append(" near ").append(area);
        }
        if (stamp.mocked()) {
            where.append(" (simulated location)");
        }
        if (stamp.far() && stamp.distanceMeters() != null) {
            where.append(" (").append(Labels.distance(stamp.distanceMeters())).append(" from the address)");
        }
        lines.add(where.toString());
        lines.add(stamp.device() + " for " + professional + ", booking " + reference);
        return lines;
    }

    /**
     * The area and city of an address line as the apps write it ("Flat 3, 7 Lake View Road, Adyar, Chennai
     * (near the temple) 600020" → "Adyar, Chennai"): the landmark and pincode left out, then the last two parts,
     * or the last part of a shorter line. The house and street stay off the photo.
     */
    public static String areaOf(String address) {
        if (address == null) {
            return null;
        }
        String line = address.replaceAll("\\([^)]*\\)", " ").replaceAll("\\b\\d{6}\\b", " ").strip();
        List<String> parts = new ArrayList<>();
        for (String part : line.split(",")) {
            if (!part.isBlank()) {
                parts.add(part.strip());
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        return parts.size() >= 3 ? parts.get(parts.size() - 2) + ", " + parts.get(parts.size() - 1)
                : parts.get(parts.size() - 1);
    }
}
