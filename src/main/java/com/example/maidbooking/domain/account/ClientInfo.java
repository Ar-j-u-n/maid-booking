package com.example.maidbooking.domain.account;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What an app says about itself and the phone it runs on, read from the {@code X-Client-*} and {@code X-Install-Id}
 * headers of a request. Every field is optional (an old app, a web page or curl sends none), and every field is a
 * claim, not a proof: use it to support people and to spot patterns, never to grant anything. The proof of a real
 * phone is the attestation token ({@code IntegrityGuard}), which is never part of this record.
 *
 * <p>Values are cleaned on the way in ({@link #of}), so a header can't put line breaks, control characters or
 * markup into a log line or the admin portal: only letters, digits, spaces and {@code . _ - + : / ( ) ,} are kept,
 * each value is cut to {@link #MAX_LENGTH}, and the install id must be a UUID.
 *
 * @param app       which app: {@code customer}, {@code partner} or {@code admin}
 * @param version   the version people read ({@code 1.0})
 * @param build     the store's build number (versionCode, CFBundleVersion)
 * @param platform  {@code android}, {@code ios} or {@code web}
 * @param os        the operating system's version ({@code 15}, {@code 18.2})
 * @param device    maker and model ({@code samsung SM-S911B}, {@code Apple iPhone15,3})
 * @param locale    the phone's language and region ({@code en-IN})
 * @param timeZone  the phone's time zone ({@code Asia/Kolkata})
 * @param installId a random UUID the app made on its first launch: the same install, not the same person or phone
 */
public record ClientInfo(String app, String version, Integer build, String platform, String os, String device,
                         String locale, String timeZone, String installId) {

    /** The longest value kept from any header. */
    public static final int MAX_LENGTH = 64;

    /** A request that said nothing about itself. */
    public static final ClientInfo UNKNOWN = new ClientInfo(null, null, null, null, null, null, null, null, null);

    private static final Pattern NOT_ALLOWED = Pattern.compile("[^A-Za-z0-9 ._+:/(),-]");
    private static final Pattern SPACES = Pattern.compile(" {2,}");
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** Builds one from raw header values (any of them null), cleaning each as the class describes. */
    public static ClientInfo of(String app, String version, String build, String platform, String os, String device,
                                String locale, String timeZone, String installId) {
        ClientInfo info = new ClientInfo(lower(app), clean(version), number(build), lower(platform), clean(os),
                clean(device), clean(locale), clean(timeZone), uuid(installId));
        return info.isKnown() ? info : UNKNOWN;
    }

    /** Whether the request said anything about itself: an app and an install id, at least. */
    public boolean isKnown() {
        return app != null && installId != null;
    }

    /** Keeps the allowed characters, folds runs of spaces, trims and cuts; null when nothing is left. */
    static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String kept = SPACES.matcher(NOT_ALLOWED.matcher(raw).replaceAll("")).replaceAll(" ").trim();
        if (kept.length() > MAX_LENGTH) {
            kept = kept.substring(0, MAX_LENGTH).trim();
        }
        return kept.isEmpty() ? null : kept;
    }

    private static String lower(String raw) {
        String kept = clean(raw);
        return kept == null ? null : kept.toLowerCase(Locale.ROOT);
    }

    private static Integer number(String raw) {
        String kept = clean(raw);
        if (kept == null || kept.length() > 9 || !kept.chars().allMatch(Character::isDigit)) {
            return null;
        }
        return Integer.valueOf(kept);
    }

    private static String uuid(String raw) {
        if (raw == null) {
            return null;
        }
        String kept = raw.trim().toLowerCase(Locale.ROOT);
        return UUID.matcher(kept).matches() ? kept : null;
    }
}
