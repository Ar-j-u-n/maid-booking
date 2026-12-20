package com.example.maidbooking.domain.release;

/**
 * The release of one app on one platform: the newest build ({@code latestBuild}, shown as {@code latestVersion}),
 * the lowest build still supported ({@code minimumBuild}), where to get it, and what is new. Builds are the stores'
 * whole numbers (Android's versionCode, iOS's CFBundleVersion); the version is only for people to read.
 */
public record ReleasePolicy(String latestVersion, int latestBuild, int minimumBuild, String storeUrl,
                            String releaseNotes) {

    public ReleasePolicy {
        if (latestVersion == null || latestVersion.isBlank()) {
            throw new IllegalArgumentException("latest-version is required");
        }
        if (latestBuild < 1) {
            throw new IllegalArgumentException("latest-build must be 1 or more, was " + latestBuild);
        }
        if (minimumBuild < 1 || minimumBuild > latestBuild) {
            throw new IllegalArgumentException(
                    "minimum-build must be between 1 and latest-build (" + latestBuild + "), was " + minimumBuild);
        }
        if (storeUrl == null || storeUrl.isBlank()) {
            throw new IllegalArgumentException("store-url is required");
        }
        releaseNotes = releaseNotes == null || releaseNotes.isBlank() ? null : releaseNotes.strip();
    }

    /** Below the minimum: HARD; below the latest: SOFT; else (a newer build than we know of too): NONE. */
    public UpdateKind updateFor(int installedBuild) {
        if (installedBuild < minimumBuild) {
            return UpdateKind.HARD;
        }
        return installedBuild < latestBuild ? UpdateKind.SOFT : UpdateKind.NONE;
    }
}
