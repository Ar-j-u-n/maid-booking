package com.example.maidbooking.api;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
import java.time.ZoneOffset;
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

/**
 * The contract the Maid on Demand app codes against, over HTTP, on the seeded demo catalogue.
 * Clock fixed at Mon 4 Jan 2027 09:00 IST (03:30Z). Each test books its own slot: the context is shared.
 */
@SpringBootTest(properties = "auth.enforce=false") // calls the API without signing in (dev profile only)
@AutoConfigureMockMvc
class CustomerAppApiTest {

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

    private ResultActions post(String url, String key, String body) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(key == null ? request : request.header("Idempotency-Key", key));
    }

    private static String booking(String maidId, String service, String start, String end, String mobile) {
        return """
                {"maidId":"%s","customerId":"cust-9876543210","type":"SCHEDULED","service":"%s",
                 "start":"%s","end":"%s",
                 "customer":{"name":"Priya Sharma","mobile":"%s","address":"Flat 4B, 12th Main, Indiranagar"}}
                """.formatted(maidId, service, start, end, mobile);
    }

    @Test
    void daySearchAndSlotsShowTheSeededCatalogue() throws Exception {
        mvc.perform(get("/api/v1/maids/search/day")
                        .param("locality", "Indiranagar").param("service", "CLEANING").param("date", "2027-01-05"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].maid.id").value("pro-lakshmi"))
                .andExpect(jsonPath("$[0].maid.reviewCount").value(388))
                .andExpect(jsonPath("$[0].maid.serviceRates.CLEANING").value(499.0))
                .andExpect(jsonPath("$[0].price").value(499.0))
                .andExpect(jsonPath("$[0].earliestSlot.start").value("2027-01-05T01:30:00Z"))
                .andExpect(jsonPath("$[0].matchingSlots").value(8));

        mvc.perform(get("/api/v1/maids/pro-asha/slots").param("service", "COOKING").param("date", "2027-01-04"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(549.0))
                .andExpect(jsonPath("$.slots[0].start").value("2027-01-04T04:30:00Z"))
                .andExpect(jsonPath("$.maid.languages", hasSize(3)));

        mvc.perform(get("/api/v1/maids/pro-asha/slots").param("service", "CLEANING").param("date", "2027-01-20"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("7 days")));
    }

    @Test
    void holdPayCancelWithRetriesAndReplays() throws Exception {
        String body = booking("pro-asha", "CLEANING", "2027-01-05T16:00:00+05:30", "2027-01-05T17:00:00+05:30",
                "98765 43210");
        String id = JsonPath.read(post("/api/v1/bookings", "create-asha-16", body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.maidName").value("Asha Nair"))
                .andExpect(jsonPath("$.locality").value("Indiranagar"))
                .andExpect(jsonPath("$.holdExpiresAt").value("2027-01-04T03:40:00Z"))
                .andExpect(jsonPath("$.customer.mobile").value("9876543210"))
                .andExpect(jsonPath("$.activeTotal").value(449.0))
                .andReturn().getResponse().getContentAsString(), "$.id");

        post("/api/v1/bookings", "create-asha-16", body)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id));

        post("/api/v1/bookings/" + id + "/payments", "pay-asha-16", """
                {"method":"CARD","details":{"cardToken":"tok_visa_4242"}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        mvc.perform(get("/api/v1/bookings/{id}", id))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.latestPayment.method").value("CARD"))
                .andExpect(jsonPath("$.cancel.allowed").value(true)); // the app shows Cancel only on the server's word

        String cancel = """
                {"scope":"SINGLE_OCCURRENCE"}""";
        post("/api/v1/bookings/" + id + "/cancellations", "cancel-asha-16", cancel)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.status").value("CANCELLED"))
                .andExpect(jsonPath("$.totalRefunded").value(449.0));
        post("/api/v1/bookings/" + id + "/cancellations", "cancel-asha-16", cancel)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.totalRefunded").value(449.0));
        post("/api/v1/bookings/" + id + "/cancellations", "cancel-asha-16-new", cancel)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CANCELLED"));
        mvc.perform(get("/api/v1/bookings/{id}", id)) // and the booking says so before anyone tries
                .andExpect(jsonPath("$.cancel.allowed").value(false))
                .andExpect(jsonPath("$.cancel.reason").value("ALREADY_CANCELLED"));
        mvc.perform(get("/api/v1/bookings").param("customerId", "cust-9876543210"))
                .andExpect(jsonPath("$[?(@.id == '" + id + "')].totalRefunded").value(449.0));
    }

    @Test
    void conflictsDeclinesAndBadDetailsAreTellable() throws Exception {
        post("/api/v1/bookings", "create-kavya-1",
                booking("pro-kavya", "CLEANING", "2027-01-06T10:00:00+05:30", "2027-01-06T11:00:00+05:30", "9876543210"))
                .andExpect(status().isCreated());
        post("/api/v1/bookings", "create-kavya-2",
                booking("pro-kavya", "CLEANING", "2027-01-06T10:00:00+05:30", "2027-01-06T11:00:00+05:30", "9123456780"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SLOT_UNAVAILABLE"));
        post("/api/v1/bookings", "create-kavya-1",
                booking("pro-kavya", "CLEANING", "2027-01-06T11:00:00+05:30", "2027-01-06T12:00:00+05:30", "9876543210"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        post("/api/v1/bookings", null,
                booking("pro-kavya", "CLEANING", "2027-01-06T12:00:00+05:30", "2027-01-06T13:00:00+05:30", "12345"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("customer.mobile")));

        String id = JsonPath.read(post("/api/v1/bookings", null,
                booking("pro-kavya", "DISHWASHING", "2027-01-06T14:00:00+05:30", "2027-01-06T15:00:00+05:30", "9876543210"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        post("/api/v1/bookings/" + id + "/payments", "pay-declined", """
                {"method":"UPI","details":{"vpa":"decline@okbank"}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.amount").value(319.0));
        mvc.perform(get("/api/v1/bookings/{id}", id))
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.latestPayment.status").value("FAILED"));
    }
}
