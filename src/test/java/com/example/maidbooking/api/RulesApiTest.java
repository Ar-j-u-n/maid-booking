package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Quotes, the rules in force, slot surcharges, tips, the refund preview and publishing a rule version, with
 * sign-in enforced. Its own context (its own admin number), so the version it publishes stays here. The clock
 * is Monday 4 Jan 2027, 09:00 IST; Asha (pro-asha) charges ₹449 for cleaning.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000098"})
@AutoConfigureMockMvc
class RulesApiTest {

    @TestConfiguration
    static class Clocks {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Fixtures.NOW);
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;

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

    @Test
    void anyoneCanReadTheRulesAndGetAQuote() throws Exception {
        send(get("/api/v1/rules/current"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.pricing.durationsMinutes", hasSize(4)))
                .andExpect(jsonPath("$.pricing.tipOptions[0]").value(20))
                .andExpect(jsonPath("$.cancellation.tiers[0].hoursBefore").value(24));

        send(post("/api/v1/quotes"), null, """
                {"maidId":"pro-asha","service":"CLEANING","start":"2027-01-09T09:00:00+05:30","tip":30}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ruleVersion").value(1))
                .andExpect(jsonPath("$.lines", hasSize(3)))
                .andExpect(jsonPath("$.lines[0].label").value("Cleaning, 60 min"))
                .andExpect(jsonPath("$.lines[0].amount").value(449.00))
                .andExpect(jsonPath("$.lines[1].label").value("Weekend morning"))
                .andExpect(jsonPath("$.lines[1].amount").value(20.00))
                .andExpect(jsonPath("$.lines[2].label").value("Tip for Asha"))
                .andExpect(jsonPath("$.total").value(499.00))
                .andExpect(jsonPath("$.gstIncluded").value(22.33))
                .andExpect(jsonPath("$.arriveBy").value("2027-01-09T04:00:00Z"))
                .andExpect(jsonPath("$.refunds", hasSize(2)))
                .andExpect(jsonPath("$.tipOptions", hasSize(3)))
                .andExpect(jsonPath("$.refunds[1].refund").value(264.50))
                .andExpect(jsonPath("$.cancellationPolicy").value(startsWith("Full refund up to 24 hours")));

        send(post("/api/v1/quotes"), null, """
                {"maidId":"pro-asha","service":"CLEANING","start":"2027-01-09T09:00:00+05:30","durationMinutes":45}""")
                .andExpect(status().isBadRequest());
    }

    @Test
    void slotsShowTheirSurchargeAndABookingKeepsItsTipAndVersion() throws Exception {
        send(get("/api/v1/maids/pro-asha/slots?service=CLEANING&date=2027-01-09"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ruleVersion").value(1))
                .andExpect(jsonPath("$.slots[?(@.start == '2027-01-09T03:30:00Z')].surcharge").value(20.00))
                .andExpect(jsonPath("$.slots[?(@.start == '2027-01-09T03:30:00Z')].surchargeLabel").value("Weekend morning"))
                .andExpect(jsonPath("$.slots[?(@.start == '2027-01-09T07:30:00Z')].surcharge").value(0.00));

        String customer = signIn("CUSTOMER", "9845022222");
        String booking = JsonPath.read(send(post("/api/v1/bookings").header("Idempotency-Key", "rules-1"), customer, """
                        {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                         "start":"2027-01-09T09:00:00+05:30","end":"2027-01-09T10:00:00+05:30","tip":30}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.occurrences[0].price").value(499.00))
                .andExpect(jsonPath("$.occurrences[0].surcharge").value(20.00))
                .andExpect(jsonPath("$.occurrences[0].tip").value(30.00))
                .andExpect(jsonPath("$.ruleVersion").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");
        send(post("/api/v1/bookings/" + booking + "/payments").header("Idempotency-Key", "rules-pay-1"), customer, """
                {"method":"CARD","details":{"cardToken":"tok_visa_4242"}}""").andExpect(status().isCreated());

        // 5 days' notice: everything back. Nothing is cancelled by asking.
        send(get("/api/v1/bookings/" + booking + "/cancellations/preview?scope=SINGLE_OCCURRENCE"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRefunded").value(499.00))
                .andExpect(jsonPath("$.booking.status").value("CONFIRMED"));
        send(post("/api/v1/bookings").header("Idempotency-Key", "rules-2"), customer, """
                {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                 "start":"2027-01-09T11:00:00+05:30","end":"2027-01-09T12:00:00+05:30","tip":10.5}""")
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAnAdminPublishesAVersionAndBadRulesAreExplained() throws Exception {
        String current = send(get("/api/v1/rules/current"), null, null).andReturn().getResponse().getContentAsString();
        String pricing = JSON.readTree(current).get("pricing").toString();
        String slots = JSON.readTree(current).get("slots").toString();
        String draft = """
                {"effectiveFrom":"2030-01-01T00:00:00Z","note":"Pronto-style refunds","pricing":%s,"slots":%s,
                 "cancellation":{"tiers":[{"hoursBefore":6,"refundPercent":100},{"hoursBefore":3,"refundPercent":50}]},
                 "partner":{"commissionPercent":20}}""".formatted(pricing, slots);

        send(post("/api/v1/admin/rules"), null, draft).andExpect(status().isUnauthorized());
        send(post("/api/v1/admin/rules"), signIn("CUSTOMER", "9845033333"), draft).andExpect(status().isForbidden());

        String admin = signIn("ADMIN", "9000000098");
        send(post("/api/v1/admin/rules"), admin, draft)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.createdBy").isNotEmpty());
        send(get("/api/v1/rules/current"), null, null).andExpect(jsonPath("$.version").value(1)); // not until 2030
        send(get("/api/v1/admin/rules"), admin, null).andExpect(jsonPath("$", hasSize(2)));

        send(post("/api/v1/admin/rules"), admin, draft.replace("{\"effectiveFrom\"", "{\"baseVersion\":1,\"effectiveFrom\""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RULES_CHANGED"));
        send(post("/api/v1/admin/rules"), admin, draft.replace("{\"effectiveFrom\"", "{\"baseVersion\":2,\"effectiveFrom\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(3));

        send(post("/api/v1/admin/rules"), admin, draft.replace("\"refundPercent\":50", "\"refundPercent\":150"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A refund must be 0 to 100%"));
    }
}
