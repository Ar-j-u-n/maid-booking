package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Changing a booking over HTTP with sign-in enforced: moving a visit, the professional on the way, more time, and
 * the customer's choice after the company cancels. Only the booking's customer, its professional and admins get in.
 * Asha (pro-asha) signs in as 9000000001; each test uses its own customer and day.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000097"})
@AutoConfigureMockMvc
@DirtiesContext
class BookingChangesApiTest {

    private static final String UPI = "\"method\":\"UPI\",\"details\":{\"vpa\":\"maidondemand.demo@okbank\"}";

    @TestConfiguration
    static class Clocks {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Fixtures.NOW);
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    /** One sign-in per number for the whole class: the clock moves back between tests, which codes don't allow. */
    private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();

    private String signIn(String role, String mobile) throws Exception {
        String token = TOKENS.get(mobile);
        if (token == null) {
            token = freshSignIn(role, mobile);
            TOKENS.put(mobile, token);
        }
        return token;
    }

    private String freshSignIn(String role, String mobile) throws Exception {
        clock.advance(Duration.ofSeconds(31));
        String challenge = JsonPath.read(body(send(post("/api/v1/auth/code"), null,
                "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile)).andExpect(status().isCreated())),
                "$.challengeId");
        return JsonPath.read(body(send(post("/api/v1/auth/verify"), null,
                "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge)).andExpect(status().isOk())),
                "$.token");
    }

    private void at(String istTime) {
        clock.set(OffsetDateTime.parse(istTime + ":00+05:30").toInstant());
    }

    /** A paid one-hour cleaning with Asha, accepted by her. Returns {bookingId, occurrenceId}. */
    private String[] booked(String customer, String mobile, String asha, String start, String end, String key)
            throws Exception {
        String made = body(send(post("/api/v1/bookings"), customer, """
                {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                 "start":"%s:00+05:30","end":"%s:00+05:30",
                 "customer":{"name":"Demo Customer","mobile":"%s","address":"Flat 2, Test Road"}}"""
                .formatted(start, end, mobile)).andExpect(status().isCreated()));
        String id = JsonPath.read(made, "$.id");
        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", key), customer, "{" + UPI + "}")
                .andExpect(status().isCreated());
        send(post("/api/v1/bookings/" + id + "/acceptance"), asha, null).andExpect(status().isOk());
        return new String[] {id, JsonPath.read(made, "$.occurrences[0].id")};
    }

    @Test
    void theCustomerMovesAVisitAndARepeatMovesNothing() throws Exception {
        at("2027-01-04T09:00");
        String customer = signIn("CUSTOMER", "9845088101");
        String stranger = signIn("CUSTOMER", "9845088102");
        String asha = signIn("PARTNER", "9000000001");
        String[] b = booked(customer, "9845088101", asha, "2027-01-06T10:00", "2027-01-06T11:00", "chg-pay-1");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];

        send(get("/api/v1/bookings/" + b[0] + "/changes"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reschedule.allowed").value(true))
                .andExpect(jsonPath("$.recovery").value(nullValue()));
        // Their professional sees the visit's progress but not the customer's options.
        send(get("/api/v1/bookings/" + b[0] + "/changes"), asha, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reschedule").value(nullValue()));
        send(get("/api/v1/bookings/" + b[0] + "/changes"), stranger, null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_YOURS"));
        send(get(visit + "/reschedule/times"), stranger, null).andExpect(status().isForbidden());
        send(get(visit + "/reschedule/times"), asha, null).andExpect(status().isForbidden());

        send(get(visit + "/reschedule/times"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days[*].periods[*].slots[*].start", hasItem("2027-01-06T08:30:00Z")));
        send(get(visit + "/reschedule/quote").param("start", "2027-01-06T14:00:00+05:30"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sameProfessional").value(true))
                .andExpect(jsonPath("$.payNeeded").value(false));

        String move = "{\"start\":\"2027-01-06T14:00:00+05:30\"}";
        send(post(visit + "/reschedule"), customer, move).andExpect(status().isBadRequest());
        send(post(visit + "/reschedule").header("Idempotency-Key", "chg-move-1"), customer, move)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences[0].start").value("2027-01-06T08:30:00Z"))
                .andExpect(jsonPath("$.maidId").value("pro-asha"));
        send(post(visit + "/reschedule").header("Idempotency-Key", "chg-move-1"), customer, move)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        send(get("/api/v1/bookings/" + b[0] + "/changes"), customer, null)
                .andExpect(jsonPath("$.reschedule.moved").value(1));

        at("2027-01-06T13:00");
        send(post(visit + "/reschedule").header("Idempotency-Key", "chg-move-2"), customer,
                "{\"start\":\"2027-01-06T17:00:00+05:30\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RESCHEDULE_CLOSED"));
    }

    @Test
    void theProfessionalIsOnTheWayAndTheCustomerAddsTimeTheyAccept() throws Exception {
        at("2027-01-04T09:00");
        String customer = signIn("CUSTOMER", "9845088201");
        String asha = signIn("PARTNER", "9000000001");
        String lakshmi = signIn("PARTNER", "9000000002");
        String[] b = booked(customer, "9845088201", asha, "2027-01-05T15:00", "2027-01-05T16:00", "chg-pay-2");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];

        at("2027-01-05T14:00");
        send(post(visit + "/on-the-way"), customer, null).andExpect(status().isForbidden());
        send(post(visit + "/on-the-way"), lakshmi, null).andExpect(status().isForbidden());
        send(post(visit + "/on-the-way"), asha, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress[0].step").value("ON_THE_WAY"));
        at("2027-01-05T14:50");
        send(post(visit + "/arrived"), asha, null).andExpect(status().isOk());
        send(get("/api/v1/bookings/" + b[0] + "/changes"), customer, null)
                .andExpect(jsonPath("$.progress[0].step").value("ARRIVED"))
                .andExpect(jsonPath("$.extension").value(nullValue()));

        String code = JsonPath.read(body(send(get("/api/v1/bookings/" + b[0]), customer, null)), "$.startCode");
        at("2027-01-05T15:00");
        send(post(visit + "/start"), asha, "{\"code\":\"" + code + "\"}").andExpect(status().isOk());
        send(get("/api/v1/bookings/" + b[0] + "/changes"), customer, null)
                .andExpect(jsonPath("$.extension.allowed").value(true))
                .andExpect(jsonPath("$.extension.options[*].minutes", hasItem(60)));

        String more = "{\"minutes\":30," + UPI + "}";
        send(post(visit + "/extensions"), customer, more).andExpect(status().isBadRequest());
        String asked = body(send(post(visit + "/extensions").header("Idempotency-Key", "chg-more-1"), customer, more)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.extension.latest.status").value("PENDING"))
                .andExpect(jsonPath("$.extension.latest.amount").value(103.95)));
        send(post(visit + "/extensions").header("Idempotency-Key", "chg-more-1"), customer, more)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        String extensionId = JsonPath.read(asked, "$.extension.latest.id");

        String answer = "/api/v1/bookings/" + b[0] + "/extensions/" + extensionId;
        send(post(answer + "/acceptance"), customer, null).andExpect(status().isForbidden());
        send(post(answer + "/acceptance"), lakshmi, null).andExpect(status().isForbidden());
        send(post(answer + "/acceptance"), asha, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extension.latest.status").value("ACCEPTED"));
        send(get("/api/v1/bookings/" + b[0]), customer, null)
                .andExpect(jsonPath("$.occurrences[0].end").value("2027-01-05T11:00:00Z"));
    }

    @Test
    void afterTheCompanyCancelsTheCustomerChoosesMoneyWithABonus() throws Exception {
        at("2027-01-04T09:00");
        String customer = signIn("CUSTOMER", "9845088301");
        String asha = signIn("PARTNER", "9000000001");
        String admin = signIn("ADMIN", "9000000097");
        String[] b = booked(customer, "9845088301", asha, "2027-01-07T10:00", "2027-01-07T11:00", "chg-pay-3");
        String cancel = "/api/v1/admin/bookings/" + b[0] + "/company-cancellation";

        send(post(cancel), customer, "{\"reason\":\"Rain\"}").andExpect(status().isForbidden());
        send(post(cancel), admin, "{\"reason\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.reason").exists());
        send(post(cancel), admin, "{\"reason\":\"Flooding in the area\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.status").value("CANCELLED"))
                .andExpect(jsonPath("$.recovery.cause").value("COMPANY_CANCELLED"));

        send(get("/api/v1/bookings/" + b[0] + "/changes"), customer, null)
                .andExpect(jsonPath("$.recovery.choices", hasSize(3)))
                .andExpect(jsonPath("$.recovery.chosen").value(nullValue()));
        send(get("/api/v1/bookings/" + b[0] + "/recovery/times"), customer, null).andExpect(status().isOk());
        send(post("/api/v1/bookings/" + b[0] + "/recovery"), asha, "{\"choice\":\"CREDITS\"}")
                .andExpect(status().isForbidden());

        send(post("/api/v1/bookings/" + b[0] + "/recovery"), customer, "{\"choice\":\"CREDITS\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.recovery.chosen").value("CREDITS"));
        send(post("/api/v1/bookings/" + b[0] + "/recovery"), customer, "{\"choice\":\"REFUND\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RECOVERY_SETTLED"));
        send(get("/api/v1/wallet"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries[*].type", hasItem("GOODWILL")));
    }
}
