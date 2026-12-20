package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.port.AttestationVerifier;
import com.example.maidbooking.domain.integrity.IntegrityVerdict;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The device headers over HTTP: recorded on the session at sign-in, listed for an admin, signed out by an admin; and
 * the integrity policy on real handlers, with a stand-in verifier that passes the token "genuine".
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000096",
        "integrity.actions.wallet-top-up=block", "integrity.actions.referral=record"})
@AutoConfigureMockMvc
class DevicesAndIntegrityApiTest {

    private static final String ADMIN = "9000000096";
    private static final String PIXEL = "1f0e5d4c-3b2a-4918-8776-655443322110";
    private static final String IPHONE = "2a1b0c9d-8e7f-4a6b-9c5d-4e3f2a1b0c9d";

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Fixtures.NOW);
        }

        @Bean
        AttestationVerifier attestationVerifier() {
            return (token, action, client) -> "genuine".equals(token) ? IntegrityVerdict.pass()
                    : IntegrityVerdict.fail("not our app");
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    AuditTrail audit;

    @Autowired
    MutableClock clock;

    @Value("${logging.pattern.level}")
    String logPattern;

    private static MockHttpServletRequestBuilder fromPhone(MockHttpServletRequestBuilder request, String app,
                                                           String platform, String device, String installId) {
        return request.header(ClientInfoFilter.APP, app).header(ClientInfoFilter.VERSION, "1.0")
                .header(ClientInfoFilter.BUILD, "3").header(ClientInfoFilter.PLATFORM, platform)
                .header(ClientInfoFilter.OS, "15").header(ClientInfoFilter.DEVICE, device)
                .header(ClientInfoFilter.LOCALE, "en-IN").header(ClientInfoFilter.TIME_ZONE, "Asia/Kolkata")
                .header(ClientInfoFilter.INSTALL_ID, installId);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private String signIn(String role, String mobile, MockHttpServletRequestBuilder verify) throws Exception {
        String challenge = JsonPath.read(send(post("/api/v1/auth/code"), null,
                        "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.challengeId");
        return JsonPath.read(send(verify, null, "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    private String accountOf(String token) throws Exception {
        return JsonPath.read(send(get("/api/v1/me"), token, null).andReturn().getResponse().getContentAsString(),
                "$.id");
    }

    @Test
    void anAdminSeesEachSignedInPhoneAndCanSignOneOut() throws Exception {
        String onPixel = signIn("CUSTOMER", "9845066001",
                fromPhone(post("/api/v1/auth/verify"), "customer", "android", "Google Pixel 8", PIXEL));
        clock.advance(Duration.ofSeconds(31)); // the wait before another code for the same number
        String onIphone = signIn("CUSTOMER", "9845066001",
                fromPhone(post("/api/v1/auth/verify"), "customer", "ios", "Apple iPhone15,3", IPHONE));
        String account = accountOf(onPixel);
        String admin = signIn("ADMIN", ADMIN, post("/api/v1/auth/verify"));

        String body = send(get("/api/v1/admin/accounts/" + account + "/devices"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> devices = JsonPath.read(body, "$[*].client");
        assertThat(devices).extracting(d -> d.get("device")).containsExactlyInAnyOrder("Google Pixel 8",
                "Apple iPhone15,3");
        assertThat(devices).allSatisfy(d -> assertThat(d).containsEntry("app", "customer")
                .containsEntry("version", "1.0").containsEntry("build", 3).containsEntry("os", "15")
                .containsEntry("locale", "en-IN").containsEntry("timeZone", "Asia/Kolkata"));
        // Neither token, nor the session's full id, ever reaches the portal.
        assertThat(body).doesNotContain(onPixel).doesNotContain(onIphone);
        List<String> ids = JsonPath.read(body, "$[*].id");
        assertThat(ids).allSatisfy(id -> assertThat(id).hasSize(16));

        List<String> pixelIds = JsonPath.read(body, "$[?(@.client.installId == '" + PIXEL + "')].id");
        String pixelId = pixelIds.get(0);
        send(post("/api/v1/admin/accounts/" + account + "/devices/" + pixelId + "/sign-out"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].client.installId").value(IPHONE));

        send(get("/api/v1/me"), onPixel, null).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_ENDED"));
        send(get("/api/v1/me"), onIphone, null).andExpect(status().isOk());
        assertThat(audit.recent(20, account, null)).anySatisfy(e -> {
            assertThat(e.action()).isEqualTo("SESSION_REVOKED");
            assertThat(e.detail()).containsEntry("device", "Google Pixel 8");
        });

        send(post("/api/v1/admin/accounts/" + account + "/devices/" + pixelId + "/sign-out"), admin, null)
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyAnAdminSeesDevices() throws Exception {
        String customer = signIn("CUSTOMER", "9845066002",
                fromPhone(post("/api/v1/auth/verify"), "customer", "android", "Google Pixel 8", PIXEL));

        send(get("/api/v1/admin/accounts/" + accountOf(customer) + "/devices"), customer, null)
                .andExpect(status().isForbidden());
    }

    @Test
    void anAppThatSaysNothingStillSignsInAndShowsAsUnknown() throws Exception {
        String old = signIn("CUSTOMER", "9845066003", post("/api/v1/auth/verify"));
        String admin = signIn("ADMIN", ADMIN, post("/api/v1/auth/verify"));

        send(get("/api/v1/admin/accounts/" + accountOf(old) + "/devices"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].client.app").doesNotExist())
                .andExpect(jsonPath("$[0].lastSeenAt").exists());
    }

    @Test
    void aBlockedActionRefusesAPhoneWithoutAPassAndLetsAGenuineOneThrough() throws Exception {
        String customer = signIn("CUSTOMER", "9845066004",
                fromPhone(post("/api/v1/auth/verify"), "customer", "android", "Google Pixel 8", PIXEL));
        String upi = """
                {"amount":500,"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""";

        send(post("/api/v1/wallet/top-ups").header("Idempotency-Key", "integrity-top-1"), customer, upi)
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("DEVICE_CHECK_FAILED"));
        send(post("/api/v1/wallet/top-ups").header("Idempotency-Key", "integrity-top-2")
                .header(ClientInfoFilter.ATTESTATION, "forged"), customer, upi)
                .andExpect(status().isForbidden());
        send(post("/api/v1/wallet/top-ups").header("Idempotency-Key", "integrity-top-3")
                .header(ClientInfoFilter.ATTESTATION, "genuine"), customer, upi)
                .andExpect(status().isCreated());
    }

    @Test
    void aRecordedActionGoesAheadAndLeavesTheVerdictInTheAuditTrail() throws Exception {
        String customer = signIn("CUSTOMER", "9845066005",
                fromPhone(post("/api/v1/auth/verify"), "customer", "ios", "Apple iPhone15,3", IPHONE));

        send(fromPhone(post("/api/v1/wallet/referral"), "customer", "ios", "Apple iPhone15,3", IPHONE), customer,
                "{\"code\":\"NOPE99\"}")
                .andExpect(status().isBadRequest()); // the request itself went ahead: an unknown code
        assertThat(audit.recent(50, IPHONE, null)).anySatisfy(e -> {
            assertThat(e.action()).isEqualTo("DEVICE_CHECKED");
            assertThat(e.detail()).containsEntry("action", "referral").containsEntry("outcome", "MISSING")
                    .containsEntry("refused", "false");
        });
    }

    @Test
    void everyLogLineOfARequestShowsTheAppAndPhone() {
        assertThat(logPattern).contains("%X{app", "%X{appVersion", "%X{platform", "%X{device", "%X{installId");
    }
}
