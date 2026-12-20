package com.example.maidbooking.application;

import com.example.maidbooking.domain.release.ReleasePolicy;
import com.example.maidbooking.domain.release.UpdateKind;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Whether an installed app is up to date. Each app (customer, partner) on each platform (android, ios) has a
 * {@link ReleasePolicy} from configuration ({@code app-versions.*}), so a new release or a new lowest supported build
 * needs no new server. The app sends its build; this answers NONE, SOFT (offer the update) or HARD (must update).
 */
public final class AppVersionService {

    public static final List<String> APPS = List.of("customer", "partner");
    public static final List<String> PLATFORMS = List.of("android", "ios");

    /**
     * What the app shows. {@code title} and {@code message} are the customer app's words for the prompt (null when
     * there is nothing to say, and always for the partner app, which has its own English text).
     */
    public record VersionView(String latestVersion, int latestBuild, int minimumBuild, UpdateKind update,
                              String storeUrl, String title, String message, String releaseNotes) {
    }

    private final Map<String, ReleasePolicy> releases;

    /** @param releases keyed {@code "customer/android"}; every app and platform must be there */
    public AppVersionService(Map<String, ReleasePolicy> releases) {
        for (String app : APPS) {
            for (String platform : PLATFORMS) {
                if (!releases.containsKey(key(app, platform))) {
                    throw new IllegalArgumentException("No release set for " + key(app, platform));
                }
            }
        }
        this.releases = Map.copyOf(releases);
    }

    public static String key(String app, String platform) {
        return app + "/" + platform;
    }

    /** @param build the installed build number: only the build decides, never the version people read */
    public VersionView check(String app, String platform, Integer build) {
        String a = clean(app);
        String p = clean(platform);
        if (!APPS.contains(a)) {
            throw ValidationException.field("app", "app must be one of " + APPS);
        }
        if (!PLATFORMS.contains(p)) {
            throw ValidationException.field("platform", "platform must be one of " + PLATFORMS);
        }
        if (build == null || build < 0) {
            throw ValidationException.field("build", "build is required: the installed build number, 0 or more");
        }
        ReleasePolicy release = releases.get(key(a, p));
        UpdateKind update = release.updateFor(build);
        // The customer app's words for its prompt; the partner app has its own.
        boolean words = a.equals("customer") && update != UpdateKind.NONE;
        boolean hard = update == UpdateKind.HARD;
        String title = words ? Words.say(hard ? "update.hard.title" : "update.soft.title") : null;
        String message = words
                ? Words.say(hard ? "update.hard.message" : "update.soft.message", "version", release.latestVersion())
                : null;
        return new VersionView(release.latestVersion(), release.latestBuild(), release.minimumBuild(), update,
                release.storeUrl(), title, message, release.releaseNotes());
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
