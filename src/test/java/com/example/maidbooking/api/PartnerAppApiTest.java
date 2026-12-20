package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.TreeSet;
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

/**
 * The contract the partner app codes against, over HTTP, on the seeded demo catalogue (Asha signs in as
 * 9000000001). Clock fixed at Mon 4 Jan 2027 09:00 IST (03:30Z). Each test uses its own maid or slot: the
 * context is shared.
 */
@SpringBootTest(properties = "auth.enforce=false") // calls the API without signing in (dev profile only)
@AutoConfigureMockMvc
class PartnerAppApiTest {

    private static final Set<String> JOB_FIELDS = Set.of("bookingId", "occurrenceId", "service", "start", "end",
            "price", "payout", "bookingStatus", "occurrenceStatus", "partnerDecision", "visitStatus", "startedAt",
            "completedAt", "customer", "createdAt", "tasks", "boost", "photos");
    private static final Set<String> EARNINGS_FIELDS = Set.of("from", "to", "commissionPercent", "total",
            "completedVisits", "jobs");
    private static final Set<String> EARNINGS_JOB_FIELDS = Set.of("bookingId", "occurrenceId", "start", "service",
            "customerName", "amountPaid", "refunded", "payout", "status", "tip", "boost", "commission");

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

    @Autowired
    ObjectMapper json;

    private ResultActions post(String url, String body) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON);
        return mvc.perform(body == null ? request : request.content(body));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private Set<String> fields(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    /** The start code as the customer sees it on their booking. */
    private String customersCode(String bookingId) throws Exception {
        return JsonPath.read(body(mvc.perform(get("/api/v1/bookings/" + bookingId)).andExpect(status().isOk())),
                "$.startCode");
    }

    /** Books and pays a 60-minute visit as a customer would; returns the booking id. */
    private String bookAndPay(String maidId, String service, String start, String end, String key) throws Exception {
        String id = JsonPath.read(body(post("/api/v1/bookings", """
                {"maidId":"%s","customerId":"cust-9876543210","type":"SCHEDULED","service":"%s",
                 "start":"%s","end":"%s",
                 "customer":{"name":"Priya Sharma","mobile":"9876543210","address":"Flat 4B, 12th Main, Indiranagar"}}
                """.formatted(maidId, service, start, end)).andExpect(status().isCreated())), "$.id");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/v1/bookings/{id}/payments", id)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"method":"UPI","details":{"vpa":"priya@okbank"}}"""))
                .andExpect(status().isCreated());
        return id;
    }

    @Test
    void signInBookAcceptStartCompleteAndEarn() throws Exception {
        post("/api/v1/partners/session", """
                {"mobile":"+91 90000 00001"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("pro-asha"))
                .andExpect(jsonPath("$.name").value("Asha Nair"))
                .andExpect(jsonPath("$.mobile").value("9000000001"));

        // Starts in 10 minutes, so it can be started now (from 15 minutes before)
        String id = bookAndPay("pro-asha", "CLEANING", "2027-01-04T09:10:00+05:30", "2027-01-04T10:10:00+05:30",
                "pay-partner-asha");

        String jobs = body(mvc.perform(get("/api/v1/partners/pro-asha/jobs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].bookingId").value(id))
                .andExpect(jsonPath("$[0].service").value("CLEANING"))
                .andExpect(jsonPath("$[0].start").value("2027-01-04T03:40:00Z"))
                .andExpect(jsonPath("$[0].end").value("2027-01-04T04:40:00Z"))
                .andExpect(jsonPath("$[0].price").value(449.0))
                .andExpect(jsonPath("$[0].payout").value(359.2))
                .andExpect(jsonPath("$[0].bookingStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].occurrenceStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$[0].partnerDecision").value("PENDING"))
                .andExpect(jsonPath("$[0].visitStatus").value("SCHEDULED"))
                .andExpect(jsonPath("$[0].startedAt").value(nullValue()))
                .andExpect(jsonPath("$[0].customer.name").value("Priya Sharma"))
                .andExpect(jsonPath("$[0].customer.mobile").value("9876543210"))
                .andExpect(jsonPath("$[0].customer.address").value("Flat 4B, 12th Main, Indiranagar"))
                .andExpect(jsonPath("$[0].createdAt").value("2027-01-04T03:30:00Z"))
                // A booking of one service reads as one task of it.
                .andExpect(jsonPath("$[0].tasks", hasSize(1)))
                .andExpect(jsonPath("$[0].tasks[0].serviceId").value("cleaning"))
                .andExpect(jsonPath("$[0].tasks[0].name").value("Cleaning"))
                .andExpect(jsonPath("$[0].tasks[0].minutes").value(60)));
        assertThat(fields(json.readTree(jobs).get(0))).isEqualTo(new TreeSet<>(JOB_FIELDS));
        String occurrenceId = JsonPath.read(jobs, "$[0].occurrenceId");
        String visit = "/api/v1/bookings/" + id + "/occurrences/" + occurrenceId;

        post(visit + "/start", """
                {"code":"0000"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_ACCEPTED"));

        String accepted = body(post("/api/v1/bookings/" + id + "/acceptance", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.partnerDecision").value("ACCEPTED"))
                .andExpect(jsonPath("$.startCode").value(nullValue())) // only the customer knows it
                .andExpect(jsonPath("$.occurrences[0].visitStatus").value("SCHEDULED")));
        post("/api/v1/bookings/" + id + "/acceptance", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.partnerDecision").value("ACCEPTED"));
        String code = customersCode(id);
        assertThat(code).matches("[0-9]{4}");

        post(visit + "/start", """
                {"code":"%s"}""".formatted(code.equals("0000") ? "0001" : "0000"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WRONG_START_CODE"));
        post(visit + "/start", "{}").andExpect(status().isBadRequest());
        post(visit + "/complete", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_STARTED"));

        post(visit + "/start", """
                {"code":"%s"}""".formatted(code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences[0].visitStatus").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.occurrences[0].startedAt").value("2027-01-04T03:30:00Z"))
                .andExpect(jsonPath("$.occurrences[0].completedAt").value(nullValue()));
        post(visit + "/start", """
                {"code":"%s"}""".formatted(code))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences[0].visitStatus").value("IN_PROGRESS"));

        post("/api/v1/bookings/" + id + "/cancellations", """
                {"scope":"SINGLE_OCCURRENCE"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_STARTED"));

        post(visit + "/complete", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences[0].visitStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.occurrences[0].completedAt").value("2027-01-04T03:30:00Z"))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        post(visit + "/complete", null).andExpect(status().isOk());

        String earnings = body(mvc.perform(get("/api/v1/partners/pro-asha/earnings")
                        .param("from", "2027-01-01").param("to", "2027-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2027-01-01"))
                .andExpect(jsonPath("$.to").value("2027-01-31"))
                .andExpect(jsonPath("$.commissionPercent").value(20))
                .andExpect(jsonPath("$.total").value(359.2))
                .andExpect(jsonPath("$.completedVisits").value(1))
                .andExpect(jsonPath("$.jobs", hasSize(1)))
                .andExpect(jsonPath("$.jobs[0].bookingId").value(id))
                .andExpect(jsonPath("$.jobs[0].occurrenceId").value(occurrenceId))
                .andExpect(jsonPath("$.jobs[0].start").value("2027-01-04T03:40:00Z"))
                .andExpect(jsonPath("$.jobs[0].service").value("CLEANING"))
                .andExpect(jsonPath("$.jobs[0].customerName").value("Priya Sharma"))
                .andExpect(jsonPath("$.jobs[0].amountPaid").value(449.0))
                .andExpect(jsonPath("$.jobs[0].refunded").value(0))
                .andExpect(jsonPath("$.jobs[0].payout").value(359.2))
                .andExpect(jsonPath("$.jobs[0].status").value("COMPLETED")));
        JsonNode earned = json.readTree(earnings);
        assertThat(fields(earned)).isEqualTo(new TreeSet<>(EARNINGS_FIELDS));
        assertThat(fields(earned.get("jobs").get(0))).isEqualTo(new TreeSet<>(EARNINGS_JOB_FIELDS));

        mvc.perform(get("/api/v1/partners/pro-asha/earnings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value("2026-12-05"))
                .andExpect(jsonPath("$.to").value("2027-01-11"));
    }

    @Test
    @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD) // the declined booking moves to someone else
    void aDeclinedBookingGoesToAnotherProfessional() throws Exception {
        String unpaid = JsonPath.read(body(post("/api/v1/bookings", """
                {"maidId":"pro-lakshmi","customerId":"cust-1","type":"SCHEDULED","service":"CLEANING",
                 "start":"2027-01-05T13:00:00+05:30","end":"2027-01-05T14:00:00+05:30"}""")), "$.id");
        post("/api/v1/bookings/" + unpaid + "/acceptance", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_PAID"));

        String id = bookAndPay("pro-lakshmi", "CLEANING", "2027-01-05T10:00:00+05:30", "2027-01-05T11:00:00+05:30",
                "pay-partner-lakshmi");

        String code = customersCode(id);

        // Another professional in Bengaluru who cleans is free then: they're asked instead, and nothing is refunded.
        post("/api/v1/bookings/" + id + "/decline", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("HANDED_ON"))
                .andExpect(jsonPath("$.booking").value(nullValue()))
                .andExpect(jsonPath("$.totalRefunded").value(0));
        String customerView = body(mvc.perform(get("/api/v1/bookings/" + id)));
        assertThat((String) JsonPath.read(customerView, "$.maidId")).isNotEqualTo("pro-lakshmi");
        assertThat((String) JsonPath.read(customerView, "$.partnerDecision")).isEqualTo("PENDING");
        assertThat((String) JsonPath.read(customerView, "$.status")).isEqualTo("CONFIRMED");
        assertThat((String) JsonPath.read(customerView, "$.startCode")).isEqualTo(code);
        assertThat(((Number) JsonPath.read(customerView, "$.totalRefunded")).doubleValue()).isZero();
        assertThat((String) JsonPath.read(customerView, "$.display.note"))
                .startsWith("Lakshmi couldn't take it, so we've asked ");

        // Repeating it changes nothing.
        post("/api/v1/bookings/" + id + "/decline", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRefunded").value(0));

        mvc.perform(get("/api/v1/partners/pro-lakshmi/jobs"))
                .andExpect(jsonPath("$[?(@.bookingId == '" + id + "')]", hasSize(0)))
                .andExpect(jsonPath("$[?(@.bookingId == '" + unpaid + "')]", hasSize(0)));
    }

    @Test
    void startingLaterThanFifteenMinutesBeforeIsTooEarly() throws Exception {
        String id = bookAndPay("pro-kavya", "CLEANING", "2027-01-05T10:00:00+05:30", "2027-01-05T11:00:00+05:30",
                "pay-partner-kavya");
        String accepted = body(post("/api/v1/bookings/" + id + "/acceptance", null).andExpect(status().isOk()));

        post("/api/v1/bookings/" + id + "/occurrences/" + JsonPath.read(accepted, "$.occurrences[0].id") + "/start",
                """
                {"code":"%s"}""".formatted(customersCode(id)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOO_EARLY"));
    }

    @Test
    void signInRefusesUnknownAndMalformedNumbers() throws Exception {
        post("/api/v1/partners/session", """
                {"mobile":"9876543210"}""").andExpect(status().isNotFound());
        post("/api/v1/partners/session", """
                {"mobile":"12345"}""").andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/partners/nobody/jobs")).andExpect(status().isNotFound());
        // A professional's number is her login: never shown to the public.
        mvc.perform(get("/api/v1/maids/pro-geetha")).andExpect(jsonPath("$.mobile").value(nullValue()));
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/partners/session'].post").exists())
                .andExpect(jsonPath("$.paths['/api/v1/bookings/{bookingId}/occurrences/{occurrenceId}/start'].post")
                        .exists());
    }

    @Test
    void scheduleReplacesHoursServicesAndPrices() throws Exception {
        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON).content("""
                        {"days":["MONDAY","TUESDAY"],"from":"07:00","to":"09:00",
                         "services":{"COOKING":520,"DISHWASHING":260}}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("pro-prakash"))
                .andExpect(jsonPath("$.mobile").value("9000000008"))
                .andExpect(jsonPath("$.hourlyRate").value(260.0))
                .andExpect(jsonPath("$.serviceRates.COOKING").value(520.0))
                .andExpect(jsonPath("$.availability", hasSize(1)))
                .andExpect(jsonPath("$.availability[0].days", hasSize(2)));
        mvc.perform(get("/api/v1/maids/pro-prakash/slots").param("service", "COOKING").param("date", "2027-01-05"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(520.0))
                .andExpect(jsonPath("$.slots", hasSize(2)));

        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON).content("""
                        {"days":[],"from":"07:00","to":"09:00","services":{"COOKING":520}}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON).content("""
                        {"days":["MONDAY"],"from":"09:00","to":"07:00","services":{"COOKING":520}}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON).content("""
                        {"days":["MONDAY"],"from":"07:00","to":"09:00","services":{"COOKING":0}}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/maids/nobody/schedule").contentType(MediaType.APPLICATION_JSON).content("""
                        {"days":["MONDAY"],"from":"07:00","to":"09:00","services":{"COOKING":520}}"""))
                .andExpect(status().isNotFound());
    }

    @Test
    void aProfessionalChoosesBoostedVisitsWithTheirHoursAndOnlyTheySeeTheChoice() throws Exception {
        String hours = """
                "days":["MONDAY"],"from":"07:00","to":"09:00","services":{"COOKING":520}""";
        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + hours + ",\"openToBoosts\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openToBoosts").value(true));
        // Left out, the choice stays as it is.
        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + hours + "}"))
                .andExpect(jsonPath("$.openToBoosts").value(true));
        // Customers never see it.
        mvc.perform(get("/api/v1/maids/pro-prakash"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openToBoosts").doesNotExist());

        mvc.perform(put("/api/v1/maids/pro-prakash/schedule").contentType(MediaType.APPLICATION_JSON)
                        .content("{" + hours + ",\"openToBoosts\":false}"))
                .andExpect(jsonPath("$.openToBoosts").value(false));
    }
}
