package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.LiveUpdates;
import com.jayway.jsonpath.JsonPath;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** GET /api/v1/events: a booking's customer and professional hear about each change; nobody else does. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext
class EventsApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    LiveUpdates live;

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private String signIn(String role, String mobile) throws Exception {
        String challenge = JsonPath.read(send(post("/api/v1/auth/code"), null,
                        "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.challengeId");
        return JsonPath.read(send(post("/api/v1/auth/verify"), null,
                        "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    /** Opens the stream; what the server writes collects in the returned response. */
    private MockHttpServletResponse listen(String token) throws Exception {
        return send(get("/api/v1/events").accept(MediaType.TEXT_EVENT_STREAM), token, null)
                .andExpect(request().asyncStarted())
                .andReturn().getResponse();
    }

    private static String waitFor(MockHttpServletResponse stream, Predicate<String> seen) throws Exception {
        long until = System.currentTimeMillis() + 3_000;
        while (System.currentTimeMillis() < until) {
            String text = stream.getContentAsString();
            if (seen.test(text)) {
                return text;
            }
            Thread.sleep(25);
        }
        return stream.getContentAsString();
    }

    @Test
    void theCustomerAndTheProfessionalHearOfEachChangeAndNobodyElseDoes() throws Exception {
        String customer = signIn("CUSTOMER", "9845077101");
        String stranger = signIn("CUSTOMER", "9845077102");
        String asha = signIn("PARTNER", "9000000001");
        MockHttpServletResponse theirs = listen(customer);
        MockHttpServletResponse hers = listen(asha);
        MockHttpServletResponse others = listen(stranger);
        assertThat(theirs.getContentAsString()).contains("event:ready");
        assertThat(live.subscribers()).isGreaterThanOrEqualTo(4); // the professional listens as account and as pro

        String id = JsonPath.read(send(post("/api/v1/bookings"), customer, """
                {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                 "start":"2027-01-05T10:00:00+05:30","end":"2027-01-05T11:00:00+05:30",
                 "customer":{"name":"Demo Customer","mobile":"9845077101","address":"Flat 2, Test Road"}}""")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", "events-pay-1"), customer,
                "{\"method\":\"UPI\",\"details\":{\"vpa\":\"maidondemand.demo@okbank\"}}")
                .andExpect(status().isCreated());

        String event = "event:booking\ndata:{\"id\":\"" + id + "\"}";
        assertThat(waitFor(theirs, t -> t.contains(event))).contains(event);
        assertThat(waitFor(hers, t -> t.contains(event))).contains(event);
        // Booking and paying within a moment is one change to hear about, not two.
        assertThat(theirs.getContentAsString().split(java.util.regex.Pattern.quote(event), -1)).hasSizeLessThanOrEqualTo(3);
        assertThat(others.getContentAsString()).doesNotContain(id);
        // Only the id travels: no names, numbers or codes.
        assertThat(theirs.getContentAsString()).doesNotContain("Demo Customer").doesNotContain("9845077101");
    }

    @Test
    void itNeedsASignedInAccount() throws Exception {
        send(get("/api/v1/events").accept(MediaType.TEXT_EVENT_STREAM), null, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
        send(get("/api/v1/events").accept(MediaType.TEXT_EVENT_STREAM), "not-a-token", null)
                .andExpect(status().isUnauthorized());
    }
}
