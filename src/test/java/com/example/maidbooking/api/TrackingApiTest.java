package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.VisitTracking;
import com.example.maidbooking.application.port.VisitLocationStore;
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
 * Following a visit to the door over HTTP with sign-in enforced: who may send a point and when, who sees it and for
 * how long, the distance and time away, and the visit on the customer's Home. Asha (pro-asha) signs in as 9000000001,
 * Lakshmi as 9000000002; each test uses its own customer and day.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000097"})
@AutoConfigureMockMvc
@DirtiesContext
class TrackingApiTest {

    private static final String UPI = "\"method\":\"UPI\",\"details\":{\"vpa\":\"maidondemand.demo@okbank\"}";
    /** The customer's home, and where Asha is on the way: about 4.5 km apart, 15 minutes at 18 km/h. */
    private static final String HOME = "\"lat\":12.9719,\"lng\":77.6412";
    private static final String ON_THE_ROAD = "{\"lat\":12.9352,\"lng\":77.6245,\"accuracyMeters\":12}";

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

    @Autowired
    VisitLocationStore points;

    @Autowired
    VisitTracking tracking;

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
            clock.advance(Duration.ofSeconds(31));
            String challenge = JsonPath.read(body(send(post("/api/v1/auth/code"), null,
                    "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile)).andExpect(status().isCreated())),
                    "$.challengeId");
            token = JsonPath.read(body(send(post("/api/v1/auth/verify"), null,
                    "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                    .andExpect(status().isOk())), "$.token");
            TOKENS.put(mobile, token);
        }
        return token;
    }

    private void at(String istTime) {
        clock.set(OffsetDateTime.parse(istTime + ":00+05:30").toInstant());
    }

    /** A paid one-hour cleaning with Asha at a home with a map point, accepted by her. Returns {bookingId, occurrenceId}. */
    private String[] booked(String customer, String mobile, String asha, String start, String end, String key)
            throws Exception {
        String made = body(send(post("/api/v1/bookings"), customer, """
                {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                 "start":"%s:00+05:30","end":"%s:00+05:30",
                 "customer":{"name":"Demo Customer","mobile":"%s","address":"Flat 2, Test Road",%s}}"""
                .formatted(start, end, mobile, HOME)).andExpect(status().isCreated()));
        String id = JsonPath.read(made, "$.id");
        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", key), customer, "{" + UPI + "}")
                .andExpect(status().isCreated());
        send(post("/api/v1/bookings/" + id + "/acceptance"), asha, null).andExpect(status().isOk());
        return new String[] {id, JsonPath.read(made, "$.occurrences[0].id")};
    }

    /** The tidier runs off the request thread, after the booking's event: wait for it, briefly. */
    private void awaitForgotten(String occurrenceId) throws InterruptedException {
        for (int i = 0; i < 50 && points.find(occurrenceId).isPresent(); i++) {
            Thread.sleep(100);
        }
        assertThat(points.find(occurrenceId)).as("point of " + occurrenceId).isEmpty();
    }

    @Test
    void onlyTheVisitsProfessionalSendsAPointAndOnlyWhileOnTheWay() throws Exception {
        at("2027-01-04T09:00");
        String customer = signIn("CUSTOMER", "9845088301");
        String asha = signIn("PARTNER", "9000000001");
        String lakshmi = signIn("PARTNER", "9000000002");
        String[] b = booked(customer, "9845088301", asha, "2027-01-11T10:00", "2027-01-11T11:00", "trk-pay-1");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];

        at("2027-01-11T09:00");
        send(post(visit + "/location"), asha, ON_THE_ROAD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_ON_THE_WAY"));
        send(post(visit + "/on-the-way"), asha, null).andExpect(status().isOk());

        send(post(visit + "/location"), customer, ON_THE_ROAD).andExpect(status().isForbidden());
        send(post(visit + "/location"), lakshmi, ON_THE_ROAD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_YOURS"));
        send(post(visit + "/location"), asha, "{\"lat\":12.9}").andExpect(status().isBadRequest());
        send(post(visit + "/location"), asha, "{\"lat\":120,\"lng\":77.6}").andExpect(status().isBadRequest());
        send(post(visit + "/location"), asha, "{\"lat\":12.9,\"lng\":77.6,\"accuracyMeters\":-1}")
                .andExpect(status().isBadRequest());
        assertThat(points.find(b[1])).isEmpty();

        send(post(visit + "/location"), asha, ON_THE_ROAD).andExpect(status().isNoContent());
        assertThat(points.find(b[1])).hasValueSatisfying(p -> {
            assertThat(p.maidId()).isEqualTo("pro-asha");
            assertThat(p.accuracyMeters()).isEqualTo(12.0);
        });

        // Once arrived the point is forgotten and no more are taken.
        at("2027-01-11T09:50");
        send(post(visit + "/arrived"), asha, null).andExpect(status().isOk());
        send(post(visit + "/location"), asha, ON_THE_ROAD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_ON_THE_WAY"));
        awaitForgotten(b[1]);
    }

    @Test
    void theCustomerFollowsTheWayWhileThePointIsFreshAndNobodyElseSeesIt() throws Exception {
        at("2027-01-04T09:00");
        String customer = signIn("CUSTOMER", "9845088302");
        String stranger = signIn("CUSTOMER", "9845088303");
        String asha = signIn("PARTNER", "9000000001");
        String admin = signIn("ADMIN", "9000000097");
        String[] b = booked(customer, "9845088302", asha, "2027-01-12T10:00", "2027-01-12T11:00", "trk-pay-2");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        String follow = "/api/v1/bookings/" + b[0] + "/tracking";

        at("2027-01-12T09:00");
        send(get(follow), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.step").value("ASSIGNED"))
                .andExpect(jsonPath("$.title").value("Asha is coming at 10:00 am"))
                .andExpect(jsonPath("$.subtitle").value("We'll show you when they set off"))
                .andExpect(jsonPath("$.professional.name").value("Asha"))
                .andExpect(jsonPath("$.home.lat").value(12.9719))
                .andExpect(jsonPath("$.steps", hasSize(5)))
                .andExpect(jsonPath("$.steps[0].key").value("ACCEPTED"))
                .andExpect(jsonPath("$.steps[0].current").value(true))
                .andExpect(jsonPath("$.steps[1].done").value(false))
                .andExpect(jsonPath("$.live").value(false))
                .andExpect(jsonPath("$.refreshSeconds").value(10));

        send(post(visit + "/on-the-way"), asha, null).andExpect(status().isOk());
        send(get(follow), customer, null)
                .andExpect(jsonPath("$.step").value("ON_THE_WAY"))
                .andExpect(jsonPath("$.live").value(false))
                .andExpect(jsonPath("$.location").value(nullValue()))
                .andExpect(jsonPath("$.subtitle").value("On the way since 9:00 am"));

        at("2027-01-12T09:10");
        send(post(visit + "/location"), asha, ON_THE_ROAD).andExpect(status().isNoContent());
        send(get(follow), customer, null)
                .andExpect(jsonPath("$.live").value(true))
                .andExpect(jsonPath("$.title").value("Asha is on the way"))
                .andExpect(jsonPath("$.subtitle").value("About 15 min away"))
                .andExpect(jsonPath("$.location.lat").value(12.9352))
                .andExpect(jsonPath("$.location.accuracyMeters").value(12.0))
                .andExpect(jsonPath("$.distanceKm").value(4.5))
                .andExpect(jsonPath("$.etaMinutes").value(15))
                .andExpect(jsonPath("$.steps[1].current").value(true))
                .andExpect(jsonPath("$.steps[1].at").value("2027-01-12T03:30:00Z"));

        // Nobody else sees where Asha is: not another customer, not Asha's app, not an admin.
        send(get(follow), stranger, null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_YOURS"));
        send(get(follow), asha, null).andExpect(status().isForbidden());
        send(get(follow), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.step").value("ON_THE_WAY"))
                .andExpect(jsonPath("$.live").value(false))
                .andExpect(jsonPath("$.location").value(nullValue()))
                .andExpect(jsonPath("$.etaMinutes").value(nullValue()));
        send(get("/api/v1/bookings/" + b[0]), customer, null)
                .andExpect(jsonPath("$.customer.lat").value(12.9719))
                .andExpect(jsonPath("$.location").doesNotExist());

        // A point older than three minutes isn't live, and the sweep forgets it.
        clock.advance(Duration.ofSeconds(181));
        send(get(follow), customer, null)
                .andExpect(jsonPath("$.live").value(false))
                .andExpect(jsonPath("$.location").value(nullValue()))
                .andExpect(jsonPath("$.subtitle").value("On the way since 9:00 am"));
        assertThat(tracking.sweep()).isEqualTo(1);
        assertThat(points.find(b[1])).isEmpty();

        // At the door: the code to start, never the point.
        send(post(visit + "/location"), asha, ON_THE_ROAD).andExpect(status().isNoContent());
        send(post(visit + "/arrived"), asha, null).andExpect(status().isOk());
        String code = JsonPath.read(body(send(get("/api/v1/bookings/" + b[0]), customer, null)), "$.startCode");
        send(get(follow), customer, null)
                .andExpect(jsonPath("$.step").value("ARRIVED"))
                .andExpect(jsonPath("$.title").value("Asha is at your door"))
                .andExpect(jsonPath("$.subtitle").value("Share code " + code + " to start"))
                .andExpect(jsonPath("$.location").value(nullValue()));
        send(get(follow), admin, null).andExpect(jsonPath("$.subtitle").value("Arrived at 9:13 am"));
        awaitForgotten(b[1]);

        at("2027-01-12T10:00");
        send(post(visit + "/start"), asha, "{\"code\":\"" + code + "\"}").andExpect(status().isOk());
        send(get(follow), customer, null)
                .andExpect(jsonPath("$.step").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.title").value("Your visit is on"))
                .andExpect(jsonPath("$.subtitle").value("Ends around 11:00 am"))
                .andExpect(jsonPath("$.steps[3].current").value(true))
                .andExpect(jsonPath("$.steps[2].done").value(true));
    }

    @Test
    void homeShowsTheVisitNearestTheDoor() throws Exception {
        at("2027-01-04T09:00");
        String customer = signIn("CUSTOMER", "9845088304");
        String asha = signIn("PARTNER", "9000000001");
        String live = "/api/v1/me/live-visit";
        send(get(live), customer, null).andExpect(status().isOk()).andExpect(jsonPath("$.visit").value(nullValue()));
        send(get(live), asha, null).andExpect(status().isForbidden());

        String[] morning = booked(customer, "9845088304", asha, "2027-01-13T10:00", "2027-01-13T11:00", "trk-pay-3");
        String[] later = booked(customer, "9845088304", asha, "2027-01-13T11:30", "2027-01-13T12:30", "trk-pay-4");

        // Not soon yet: nothing on Home.
        at("2027-01-13T07:30");
        send(get(live), customer, null).andExpect(jsonPath("$.visit").value(nullValue()));

        at("2027-01-13T08:30");
        send(get(live), customer, null)
                .andExpect(jsonPath("$.visit.bookingId").value(morning[0]))
                .andExpect(jsonPath("$.visit.step").value("ASSIGNED"))
                .andExpect(jsonPath("$.visit.title").value("Asha is coming at 10:00 am"))
                .andExpect(jsonPath("$.visit.startCode").value(nullValue()))
                .andExpect(jsonPath("$.visit.more").value(0));

        send(post("/api/v1/bookings/" + morning[0] + "/occurrences/" + morning[1] + "/on-the-way"), asha, null)
                .andExpect(status().isOk());
        at("2027-01-13T09:45");
        // The later visit is soon too, but the one on the way comes first, with its code.
        send(get(live), customer, null)
                .andExpect(jsonPath("$.visit.bookingId").value(morning[0]))
                .andExpect(jsonPath("$.visit.step").value("ON_THE_WAY"))
                .andExpect(jsonPath("$.visit.title").value("Asha is on the way"))
                .andExpect(jsonPath("$.visit.startCode").isString())
                .andExpect(jsonPath("$.visit.more").value(1));

        // Cancelled while on the way: gone from Home, its point forgotten.
        send(post("/api/v1/bookings/" + morning[0] + "/occurrences/" + morning[1] + "/location"), asha, ON_THE_ROAD)
                .andExpect(status().isNoContent());
        send(post("/api/v1/bookings/" + morning[0] + "/cancellations"), customer, "{\"scope\":\"SINGLE_OCCURRENCE\"}")
                .andExpect(status().isOk());
        awaitForgotten(morning[1]);
        send(get("/api/v1/bookings/" + morning[0] + "/tracking"), customer, null)
                .andExpect(jsonPath("$.step").value("CANCELLED"))
                .andExpect(jsonPath("$.steps[1].done").value(true))
                .andExpect(jsonPath("$.steps[1].current").value(false));
        send(get(live), customer, null)
                .andExpect(jsonPath("$.visit.bookingId").value(later[0]))
                .andExpect(jsonPath("$.visit.more").value(0));
    }
}
