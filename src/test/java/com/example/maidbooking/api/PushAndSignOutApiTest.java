package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.infrastructure.push.SimulatedPushSender;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * A device registered for push gets what live updates carry, ids only, until its session ends; signing out also
 * closes the session's live stream at once. Pushes go through the simulated sender (no credentials in tests).
 */
@SpringBootTest(properties = "auth.enforce=true")
@AutoConfigureMockMvc
@DirtiesContext
class PushAndSignOutApiTest {

    private static final String TOKEN = "fcm-token-abcdefghijklmnop:APA91b_customer";

    @Autowired
    MockMvc mvc;

    @Autowired
    LiveUpdates live;

    @Autowired
    SimulatedPushSender pushes;

    @Autowired
    DeviceRepository devices;

    private ResultActions send(MockHttpServletRequestBuilder request, String bearer, String body) throws Exception {
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    private String signIn(String mobile) throws Exception {
        String challenge = JsonPath.read(send(post("/api/v1/auth/code"), null,
                "{\"role\":\"CUSTOMER\",\"mobile\":\"" + mobile + "\"}").andReturn().getResponse()
                .getContentAsString(), "$.challengeId");
        return JsonPath.read(send(post("/api/v1/auth/verify"), null,
                "{\"challengeId\":\"" + challenge + "\",\"code\":\"123456\"}").andReturn().getResponse()
                .getContentAsString(), "$.token");
    }

    private String accountId(String bearer) throws Exception {
        return JsonPath.read(send(get("/api/v1/me"), bearer, null).andReturn().getResponse().getContentAsString(),
                "$.id");
    }

    /** Pushes and stream endings happen off the request thread: wait up to five seconds for them. */
    private static void waitUntil(BooleanSupplier done) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!done.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited five seconds").isLessThan(until);
            Thread.sleep(20);
        }
    }

    @Test
    void aRegisteredDeviceGetsPushesUntilItsSessionEnds() throws Exception {
        String bearer = signIn("9000000411");
        String account = accountId(bearer);
        send(post("/api/v1/me/devices"), bearer, "{\"token\":\"" + TOKEN + "\",\"platform\":\"ANDROID\"}")
                .andExpect(status().isNoContent());

        live.publish(List.of(LiveUpdates.account(account)), new LiveUpdates.Event("booking", "b-push-1"));
        waitUntil(() -> pushes.sent().stream()
                .anyMatch(p -> p.device().token().equals(TOKEN) && p.message().id().equals("b-push-1")));

        send(post("/api/v1/auth/sign-out"), bearer, null).andExpect(status().isNoContent());
        int before = pushes.sent().size();
        live.publish(List.of(LiveUpdates.account(account)), new LiveUpdates.Event("booking", "b-push-2"));
        waitUntil(() -> devices.findByToken(TOKEN).isEmpty());
        assertThat(pushes.sent()).hasSize(before);
    }

    @Test
    void aTokenIsOnlyEverTakenOffByItsOwnAccountAndMustLookLikeOne() throws Exception {
        String owner = signIn("9000000412");
        String other = signIn("9000000413");
        String token = "apns0123456789abcdef0123456789abcdef";
        send(post("/api/v1/me/devices"), owner, "{\"token\":\"" + token + "\",\"platform\":\"IOS\"}")
                .andExpect(status().isNoContent());

        send(delete("/api/v1/me/devices"), other, "{\"token\":\"" + token + "\"}").andExpect(status().isNoContent());
        assertThat(devices.findByToken(token)).isPresent();
        send(delete("/api/v1/me/devices"), owner, "{\"token\":\"" + token + "\"}").andExpect(status().isNoContent());
        assertThat(devices.findByToken(token)).isEmpty();

        send(post("/api/v1/me/devices"), owner, "{\"token\":\"no spaces/allowed\",\"platform\":\"IOS\"}")
                .andExpect(status().isBadRequest());
        send(post("/api/v1/me/devices"), null, "{\"token\":\"" + token + "\",\"platform\":\"IOS\"}")
                .andExpect(status().isUnauthorized());
    }

    @Test
    void signingOutClosesTheLiveStreamAtOnce() throws Exception {
        String bearer = signIn("9000000414");
        int open = live.subscribers();
        MvcResult stream = send(get("/api/v1/events").accept(MediaType.TEXT_EVENT_STREAM), bearer, null)
                .andExpect(request().asyncStarted()).andReturn();
        assertThat(live.subscribers()).isEqualTo(open + 1);
        assertThat(stream.getResponse().getContentAsString()).contains("event:ready");

        send(post("/api/v1/auth/sign-out"), bearer, null).andExpect(status().isNoContent());

        waitUntil(() -> live.subscribers() == open);
    }
}
