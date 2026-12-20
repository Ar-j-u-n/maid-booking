package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AppVersionService;
import com.example.maidbooking.domain.release.ReleasePolicy;
import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code app-versions.<app>.<platform>.*}: the latest and lowest supported build of each app, where to get it, and
 * what is new. Anything not set is build 1 of version 1.0 with that app's store page, so a fresh server asks no one
 * to update. Checked at start-up: a minimum above the latest stops the server.
 */
@ConfigurationProperties(prefix = "app-versions")
public record AppVersionsProperties(Platforms customer, Platforms partner) {

    public record Platforms(Entry android, Entry ios) {
    }

    public record Entry(String latestVersion, Integer latestBuild, Integer minimumBuild, String storeUrl,
                        String releaseNotes) {
    }

    static final String PLAY = "https://play.google.com/store/apps/details?id=";
    /** Until the apps are listed on the App Store, the App Store's front page. Replace with the app's page. */
    static final String APP_STORE = "https://apps.apple.com/";

    /** Every app and platform's release, keyed as {@link AppVersionService#key}. */
    public Map<String, ReleasePolicy> releases() {
        Map<String, ReleasePolicy> all = new HashMap<>();
        put(all, "customer", customer, "com.maidondemand.app");
        put(all, "partner", partner, "com.maidondemand.partner");
        return all;
    }

    private static void put(Map<String, ReleasePolicy> all, String app, Platforms platforms, String androidPackage) {
        all.put(AppVersionService.key(app, "android"),
                policy(platforms == null ? null : platforms.android(), PLAY + androidPackage));
        all.put(AppVersionService.key(app, "ios"), policy(platforms == null ? null : platforms.ios(), APP_STORE));
    }

    private static ReleasePolicy policy(Entry entry, String defaultStore) {
        Entry e = entry == null ? new Entry(null, null, null, null, null) : entry;
        int latest = e.latestBuild() == null ? 1 : e.latestBuild();
        return new ReleasePolicy(
                e.latestVersion() == null ? "1.0" : e.latestVersion(),
                latest,
                e.minimumBuild() == null ? 1 : e.minimumBuild(),
                e.storeUrl() == null || e.storeUrl().isBlank() ? defaultStore : e.storeUrl(),
                e.releaseNotes());
    }
}
