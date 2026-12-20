package com.example.maidbooking.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** End to end through HTTP: wiring, JSON shapes and the 400/404/409 mapping. Clock fixed at Mon 4 Jan 2027 09:00 IST. */
// Calls the customer API without signing in (dev profile only); adding a professional still needs the admin.
@SpringBootTest(properties = {"auth.enforce=false", "auth.admin-mobiles=9000000092"})
@AutoConfigureMockMvc
class BookingApiTest {

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Fixtures.NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    MockMvc mvc;

    private String maidId;

    private static final String MAID = """
            {"name":"Asha","locality":"Indiranagar","skills":["CLEANING","COOKING"],"hourlyRate":300,
             "gender":"FEMALE","rating":4.6,"timeZone":"Asia/Kolkata",
             "availability":[{"type":"WEEKLY","days":["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY","SATURDAY"],
                              "from":"08:00","to":"20:00"}]}
            """;

    private ResultActions postJson(String url, String body) throws Exception {
        return mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String scheduled(String start, String end) {
        return """
                {"maidId":"%s","customerId":"cust-1","type":"SCHEDULED","service":"CLEANING","start":"%s","end":"%s"}
                """.formatted(maidId, start, end);
    }

    private String id(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }

    /** One admin sign-in for the class: codes are rate-limited per number and the clock doesn't move. */
    private static String adminToken;

    private String adminToken() throws Exception {
        if (adminToken == null) {
            String challenge = JsonPath.read(postJson("/api/v1/auth/code", """
                    {"mobile":"9000000092","role":"ADMIN"}""").andReturn().getResponse().getContentAsString(),
                    "$.challengeId");
            adminToken = JsonPath.read(postJson("/api/v1/auth/verify", """
                    {"challengeId":"%s","code":"123456"}""".formatted(challenge)).andReturn().getResponse()
                    .getContentAsString(), "$.token");
        }
        return adminToken;
    }

    @BeforeEach
    void onboardMaid() throws Exception {
        maidId = id(mvc.perform(post("/api/v1/maids").header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(MAID))
                .andExpect(status().isCreated()));
    }

    @Test
    void searchBookPayAndCancel() throws Exception {
        mvc.perform(get("/api/v1/maids/search")
                        .param("locality", "indiranagar").param("service", "CLEANING")
                        .param("start", "2027-01-05T10:00:00+05:30").param("end", "2027-01-05T12:00:00+05:30")
                        .param("minRating", "4.5").param("gender", "FEMALE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.maid.id == '" + maidId + "')].quotedPrice").value(600.0));

        String bookingId = id(postJson("/api/v1/bookings", scheduled("2027-01-05T10:00:00+05:30", "2027-01-05T12:00:00+05:30"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.occurrences", hasSize(1))));

        String payment = """
                {"method":"UPI","details":{"vpa":"customer@okbank"}}""";
        mvc.perform(post("/api/v1/bookings/{id}/payments", bookingId).header("Idempotency-Key", "pay-1")
                        .contentType(MediaType.APPLICATION_JSON).content(payment))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        mvc.perform(post("/api/v1/bookings/{id}/payments", bookingId).header("Idempotency-Key", "pay-1")
                        .contentType(MediaType.APPLICATION_JSON).content(payment))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        mvc.perform(get("/api/v1/bookings/{id}", bookingId)).andExpect(jsonPath("$.status").value("CONFIRMED"));

        postJson("/api/v1/bookings/" + bookingId + "/cancellations", """
                {"scope":"SINGLE_OCCURRENCE"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.status").value("CANCELLED"))
                .andExpect(jsonPath("$.totalRefunded").value(600.0));
        postJson("/api/v1/bookings/" + bookingId + "/cancellations", """
                {"scope":"SINGLE_OCCURRENCE"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Invalid state transition"));
        mvc.perform(post("/api/v1/bookings/{id}/payments", bookingId).header("Idempotency-Key", "pay-2")
                        .contentType(MediaType.APPLICATION_JSON).content(payment))
                .andExpect(status().isConflict());
    }

    @Test
    void conflictsAre409() throws Exception {
        String bookingId = id(postJson("/api/v1/bookings", scheduled("2027-01-06T10:00:00Z", "2027-01-06T11:00:00Z"))
                .andExpect(status().isCreated()));

        postJson("/api/v1/bookings", scheduled("2027-01-06T10:30:00Z", "2027-01-06T11:30:00Z"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Slot unavailable"))
                .andExpect(jsonPath("$.unavailableSlots", hasSize(1)))
                // The detail names the professional, never their internal id.
                .andExpect(jsonPath("$.detail", not(containsString(maidId))))
                .andExpect(jsonPath("$.detail", containsString("isn't free at that time")));

        mvc.perform(post("/api/v1/bookings/{id}/payments", bookingId).header("Idempotency-Key", "k")
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"method":"UPI","details":{"vpa":"ab@okbank"}}""")).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/bookings/{id}/payments", bookingId).header("Idempotency-Key", "k")
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"method":"WALLET","details":{"walletId":"paytm-1"}}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Idempotency conflict"));
    }

    @Test
    void badInputIs400() throws Exception {
        postJson("/api/v1/bookings", scheduled("2027-01-05T12:00:00Z", "2027-01-05T10:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("must be after start")));
        postJson("/api/v1/bookings", scheduled("2027-01-01T10:00:00Z", "2027-01-01T11:00:00Z"))
                .andExpect(status().isBadRequest());
        postJson("/api/v1/bookings", """
                {"maidId":"x","customerId":"c","type":"WEEKLY","service":"CLEANING"}""")
                .andExpect(status().isBadRequest());
        // maidId, type and service; customerId is optional (a signed-in customer's id is used instead).
        postJson("/api/v1/bookings", "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.length()").value(3));
        mvc.perform(post("/api/v1/maids").header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON).content(MAID.replace("\"rating\":4.6", "\"rating\":7")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/bookings/any/payments").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"UPI\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Header 'Idempotency-Key' is required"));
        mvc.perform(get("/api/v1/maids/search").param("locality", "x").param("service", "SWIMMING")
                        .param("start", "2027-01-05T10:00:00Z").param("end", "2027-01-05T11:00:00Z"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void listsMaidsBookingsAndPaymentsForTheConsole() throws Exception {
        mvc.perform(get("/api/v1/maids"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == '" + maidId + "')].name").value("Asha"));

        String customer = "list-" + maidId;
        String first = id(postJson("/api/v1/bookings", scheduled("2027-01-08T10:00:00Z", "2027-01-08T11:00:00Z")
                .replace("cust-1", customer)).andExpect(status().isCreated()));
        String second = id(postJson("/api/v1/bookings", scheduled("2027-01-08T12:00:00Z", "2027-01-08T13:00:00Z")
                .replace("cust-1", customer)).andExpect(status().isCreated()));

        mvc.perform(get("/api/v1/bookings").param("customerId", customer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].id", org.hamcrest.Matchers.containsInAnyOrder(first, second)));
        mvc.perform(get("/api/v1/bookings").param("maidId", maidId).param("customerId", customer))
                .andExpect(jsonPath("$", hasSize(2)));
        mvc.perform(get("/api/v1/bookings").param("customerId", "nobody"))
                .andExpect(jsonPath("$", hasSize(0)));

        mvc.perform(post("/api/v1/bookings/{id}/payments", first).header("Idempotency-Key", "list-decline-" + first)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"CARD\",\"details\":{\"cardToken\":\"tok_decline\"}}"))
                .andExpect(jsonPath("$.status").value("FAILED"));
        mvc.perform(post("/api/v1/bookings/{id}/payments", first).header("Idempotency-Key", "list-ok-" + first)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"method\":\"CARD\",\"details\":{\"cardToken\":\"tok_visa_4242\"}}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/bookings/{id}/payments", first))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].status", org.hamcrest.Matchers.containsInAnyOrder("FAILED", "SUCCEEDED")));
        mvc.perform(get("/api/v1/bookings/{id}/payments", second)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(get("/api/v1/bookings/does-not-exist/payments")).andExpect(status().isNotFound());
    }

    @Test
    void servesTheConsoleAndApiDocs() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk());
        mvc.perform(get("/ops.html")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Maid booking API"))
                .andExpect(jsonPath("$.paths['/api/v1/bookings/{bookingId}/payments'].post").exists())
                // Swagger UI's Authorize button: the session token is sent as a Bearer header.
                .andExpect(jsonPath("$.components.securitySchemes.session.scheme").value("bearer"))
                .andExpect(jsonPath("$.security[0].session").exists());
    }

    @Test
    void unknownIdsAre404() throws Exception {
        mvc.perform(get("/api/v1/bookings/does-not-exist")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/maids/does-not-exist")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/payments/does-not-exist")).andExpect(status().isNotFound());
        postJson("/api/v1/bookings", scheduled("2027-01-05T10:00:00Z", "2027-01-05T11:00:00Z").replace(maidId, "ghost"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Not found"));
    }
}
