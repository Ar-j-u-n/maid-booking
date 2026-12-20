package com.example.maidbooking.domain.release;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ReleasePolicyTest {

    private static ReleasePolicy release(int latest, int minimum) {
        return new ReleasePolicy("1.4", latest, minimum, "https://example.test/store", "  Faster sign-in.  ");
    }

    @Test
    void belowTheMinimumMustUpdateBelowTheLatestIsOfferedItAndTheLatestIsLeftAlone() {
        ReleasePolicy release = release(14, 10);
        assertThat(release.updateFor(9)).isEqualTo(UpdateKind.HARD);
        assertThat(release.updateFor(10)).isEqualTo(UpdateKind.SOFT);
        assertThat(release.updateFor(13)).isEqualTo(UpdateKind.SOFT);
        assertThat(release.updateFor(14)).isEqualTo(UpdateKind.NONE);
        // A build newer than the server knows of (a tester's, or one still rolling out) isn't asked to update.
        assertThat(release.updateFor(15)).isEqualTo(UpdateKind.NONE);
        assertThat(release.releaseNotes()).isEqualTo("Faster sign-in.");
    }

    @Test
    void aMinimumAboveTheLatestOrMissingPartsAreRefused() {
        assertThatThrownBy(() -> release(3, 4)).hasMessageContaining("minimum-build");
        assertThatThrownBy(() -> release(3, 0)).hasMessageContaining("minimum-build");
        assertThatThrownBy(() -> release(0, 0)).hasMessageContaining("latest-build");
        assertThatThrownBy(() -> new ReleasePolicy(" ", 1, 1, "https://x.test", null)).hasMessageContaining("latest-version");
        assertThatThrownBy(() -> new ReleasePolicy("1.0", 1, 1, "", null)).hasMessageContaining("store-url");
        assertThat(new ReleasePolicy("1.0", 1, 1, "https://x.test", " ").releaseNotes()).isNull();
    }
}
