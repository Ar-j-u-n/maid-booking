package com.example.maidbooking.api;

import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * GET /api/v1/app/version with sign-in enforced: public, and the configured releases decide. Here the customer's
 * Android app is at build 14 with 10 the lowest supported; the partner's iOS app keeps the defaults (build 1).
 */
@SpringBootTest(properties = {
        "auth.enforce=true",
        "app-versions.customer.android.latest-version=1.4",
        "app-versions.customer.android.latest-build=14",
        "app-versions.customer.android.minimum-build=10",
        "app-versions.customer.android.release-notes=Pay by card or UPI in the app.",
})
@AutoConfigureMockMvc
class AppVersionApiTest {

    @Autowired
    MockMvc mvc;

    private ResultActions check(String app, String platform, String build) throws Exception {
        var request = get("/api/v1/app/version").param("version", "1.0");
        if (app != null) request.param("app", app);
        if (platform != null) request.param("platform", platform);
        if (build != null) request.param("build", build);
        return mvc.perform(request);
    }

    @Test
    void theBuildDecidesBetweenNothingAnOfferAndAMustWithTheCustomersWords() throws Exception {
        check("customer", "android", "14").andExpect(status().isOk())
                .andExpect(jsonPath("$.update").value("NONE"))
                .andExpect(jsonPath("$.latestVersion").value("1.4"))
                .andExpect(jsonPath("$.latestBuild").value(14))
                .andExpect(jsonPath("$.minimumBuild").value(10))
                .andExpect(jsonPath("$.title").value(nullValue()))
                .andExpect(jsonPath("$.storeUrl").value("https://play.google.com/store/apps/details?id=com.maidondemand.app"));
        check("customer", "android", "12").andExpect(status().isOk())
                .andExpect(jsonPath("$.update").value("SOFT"))
                .andExpect(jsonPath("$.title").value("Update available"))
                .andExpect(jsonPath("$.message").value(
                        "Version 1.4 of Maid on Demand is out. Update to get the newest fixes and features."))
                .andExpect(jsonPath("$.releaseNotes").value("Pay by card or UPI in the app."));
        check("CUSTOMER", " Android ", "9").andExpect(status().isOk())
                .andExpect(jsonPath("$.update").value("HARD"))
                .andExpect(jsonPath("$.title").value("Update needed"));
    }

    @Test
    void thePartnerAppGetsTheFactsAndUsesItsOwnWords() throws Exception {
        check("partner", "ios", "1").andExpect(status().isOk())
                .andExpect(jsonPath("$.update").value("NONE"))
                .andExpect(jsonPath("$.latestVersion").value("1.0"))
                .andExpect(jsonPath("$.storeUrl").value("https://apps.apple.com/"));
        check("partner", "ios", "0").andExpect(status().isOk())
                .andExpect(jsonPath("$.update").value("HARD"))
                .andExpect(jsonPath("$.title").value(nullValue()))
                .andExpect(jsonPath("$.message").value(nullValue()));
    }

    @Test
    void anUnknownAppPlatformOrBuildIsABadRequest() throws Exception {
        check("admin", "android", "1").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.app").isString());
        check("customer", "windows", "1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.platform").isString());
        check("customer", "android", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.build").isString());
        check("customer", "android", "-1").andExpect(status().isBadRequest());
        check("customer", "android", "seven").andExpect(status().isBadRequest());
    }
}
