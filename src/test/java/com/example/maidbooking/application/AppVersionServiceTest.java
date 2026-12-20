package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.release.ReleasePolicy;
import com.example.maidbooking.domain.release.UpdateKind;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AppVersionServiceTest {

    private static Map<String, ReleasePolicy> everyApp() {
        Map<String, ReleasePolicy> all = new HashMap<>();
        for (String app : AppVersionService.APPS) {
            for (String platform : AppVersionService.PLATFORMS) {
                all.put(AppVersionService.key(app, platform), new ReleasePolicy("2.0", 20, 5, "https://s.test/" + app, null));
            }
        }
        return all;
    }

    @Test
    void everyAppAndPlatformNeedsARelease() {
        Map<String, ReleasePolicy> missing = everyApp();
        missing.remove("partner/ios");
        assertThatThrownBy(() -> new AppVersionService(missing)).hasMessageContaining("partner/ios");
    }

    @Test
    void eachAppIsJudgedByItsOwnRelease() {
        Map<String, ReleasePolicy> all = everyApp();
        all.put("partner/android", new ReleasePolicy("3.1", 31, 30, "https://s.test/partner", "New tabs."));
        AppVersionService versions = new AppVersionService(all);
        assertThat(versions.check("customer", "android", 20).update()).isEqualTo(UpdateKind.NONE);
        AppVersionService.VersionView partner = versions.check("partner", "android", 20);
        assertThat(partner.update()).isEqualTo(UpdateKind.HARD);
        assertThat(partner.latestVersion()).isEqualTo("3.1");
        assertThat(partner.releaseNotes()).isEqualTo("New tabs.");
        assertThat(partner.title()).isNull();
        assertThat(versions.check("customer", "ios", 6).message()).contains("2.0");
    }
}
