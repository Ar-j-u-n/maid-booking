package com.example.maidbooking.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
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
 * Help and reports through the API: the questions are public; a customer whose professional didn't come is refunded at
 * once (twice), the third report waits for the support team, who settle it; nobody else can read or report on the
 * booking. The clock starts at Monday 4 Jan 2027, 09:00 IST; the visits are on Tuesday.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000095"})
@AutoConfigureMockMvc
@DirtiesContext
class SupportApiTest {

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

    private String signIn(String role, String mobile) throws Exception {
        clock.advance(Duration.ofSeconds(31));
        String challenge = JsonPath.read(body(send(post("/api/v1/auth/code"), null,
                "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile)).andExpect(status().isCreated())),
                "$.challengeId");
        return JsonPath.read(body(send(post("/api/v1/auth/verify"), null,
                "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge)).andExpect(status().isOk())),
                "$.token");
    }

    /** Books and pays (UPI) a 30-minute visit on Tuesday at {@code hour}:00. */
    private String paidVisit(String token, String addressId, int hour) throws Exception {
        String id = JsonPath.read(body(send(post("/api/v1/cart/bookings"), token, """
                {"addressId":"%s","city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30}],
                 "mode":"SCHEDULED","start":"2027-01-05T%02d:00:00+05:30","tip":0}""".formatted(addressId, hour))
                .andExpect(status().isCreated())), "$.id");
        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", "pay-" + id), token, """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""").andExpect(status().isCreated());
        return id;
    }

    @Test
    void theQuestionsArePublicWithTheRulesNumbersFilledIn() throws Exception {
        send(get("/api/v1/help"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.topics[*].id", hasItem("problems")))
                .andExpect(jsonPath("$.topics[?(@.id=='problems')].questions[*].answer",
                        hasItem(containsString("up to ₹6,000 a booking"))))
                .andExpect(jsonPath("$.topics[*].questions[*].answer", not(hasItem(containsString("{")))));
        send(get("/api/v1/support"), null, null).andExpect(status().isUnauthorized());
    }

    @Test
    void aNoShowIsRefundedAtOnceTwiceThenTheSupportTeamSettlesTheNext() throws Exception {
        String customer = signIn("CUSTOMER", "9822200401");
        String home = JsonPath.read(body(send(post("/api/v1/me/addresses"), customer, """
                {"label":"HOME","house":"Flat 4B","street":"12th Main","area":"Indiranagar","pincode":"560038"}""")
                .andExpect(status().isCreated())), "$.id");
        String first = paidVisit(customer, home, 10);
        String second = paidVisit(customer, home, 11);
        String third = paidVisit(customer, home, 12);

        clock.set(Fixtures.ist("2027-01-05T10:20"));
        send(get("/api/v1/bookings/" + first + "/support"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.visits", hasSize(0)))
                .andExpect(jsonPath("$.instantRefunds").value(true));
        send(post("/api/v1/bookings/" + first + "/support"), customer, "{\"kind\":\"NO_SHOW\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_REPORTABLE"));

        clock.set(Fixtures.ist("2027-01-05T12:31"));
        send(get("/api/v1/bookings/" + first + "/support"), customer, null)
                .andExpect(jsonPath("$.visits[0].options[0]").value("NO_SHOW"));
        send(post("/api/v1/bookings/" + first + "/support").header("Idempotency-Key", "r-1"), customer,
                "{\"kind\":\"NO_SHOW\",\"refundTo\":\"BALANCE\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolution.automatic").value(true))
                .andExpect(jsonPath("$.resolution.refundTo").value("BALANCE"));
        send(post("/api/v1/bookings/" + first + "/support").header("Idempotency-Key", "r-1"), customer,
                "{\"kind\":\"NO_SHOW\",\"refundTo\":\"BALANCE\"}")
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        send(post("/api/v1/bookings/" + second + "/support"), customer, "{\"kind\":\"NO_SHOW\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RESOLVED"));
        String open = JsonPath.read(body(send(post("/api/v1/bookings/" + third + "/support"), customer,
                "{\"kind\":\"NO_SHOW\"}").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))), "$.id");

        send(get("/api/v1/support"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cases", hasSize(3)))
                .andExpect(jsonPath("$.refunds", hasSize(2)))
                .andExpect(jsonPath("$.refunds[*].to", hasItem("BALANCE")))
                .andExpect(jsonPath("$.instantRefunds").value(false))
                .andExpect(jsonPath("$.policy.reportHours").value(24));

        // Nobody else: another customer can't read or report on the booking, nor settle reports.
        String stranger = signIn("CUSTOMER", "9822200402");
        send(get("/api/v1/bookings/" + third + "/support"), stranger, null).andExpect(status().isForbidden());
        send(post("/api/v1/bookings/" + third + "/support"), stranger, "{\"kind\":\"NO_SHOW\"}")
                .andExpect(status().isForbidden());
        send(get("/api/v1/admin/support"), customer, null).andExpect(status().isForbidden());

        String admin = signIn("ADMIN", "9000000095");
        send(get("/api/v1/admin/support?status=OPEN"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].report.id").value(open))
                .andExpect(jsonPath("$[0].customerMobile").value("9822200401"))
                .andExpect(jsonPath("$[0].refundable").isNumber())
                .andExpect(jsonPath("$[0].report.kind").value("NO_SHOW"));
        send(post("/api/v1/admin/support/" + open + "/decision"), admin, "{\"outcome\":\"NONE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.note").exists());
        send(post("/api/v1/admin/support/" + open + "/decision"), admin,
                "{\"outcome\":\"REFUND\",\"refundTo\":\"BALANCE\",\"note\":\"Sorry they didn't come.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report.status").value("RESOLVED"))
                .andExpect(jsonPath("$.report.resolution.automatic").value(false))
                .andExpect(jsonPath("$.refundable").value(0));
        send(post("/api/v1/admin/support/" + open + "/decision"), admin, "{\"outcome\":\"CREDITS\",\"amount\":5}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASE_CLOSED"));
        send(get("/api/v1/bookings/" + third), customer, null)
                .andExpect(jsonPath("$.occurrences[0].status").value("CANCELLED"));
    }
}
