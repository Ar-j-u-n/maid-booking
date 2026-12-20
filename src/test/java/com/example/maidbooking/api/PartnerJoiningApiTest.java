package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Joining from the partner app, the earnings statement with payouts, and deleting a professional's account. Demo
 * mode ({@code auth.enforce=false}), its own context; the clock starts at Monday 4 Jan 2027, 09:00 IST.
 */
@SpringBootTest(properties = {"auth.enforce=false", "auth.admin-mobiles=9000000095"})
@AutoConfigureMockMvc
class PartnerJoiningApiTest {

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

    private static final String APPLICATION = """
            {"name":"Rekha Iyer","gender":"FEMALE","locality":"%s","experienceYears":4,
             "languages":["Tamil","English"],"bio":"%s",
             "days":["MONDAY","TUESDAY","WEDNESDAY","THURSDAY","FRIDAY"],"from":"08:00","to":"18:00",
             "services":{"CLEANING":429,"DISHWASHING":279}}""";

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

    @Test
    void aNewNumberSignsUpAppliesIsTurnedDownAppliesAgainAndIsApproved() throws Exception {
        String rekha = signIn("PARTNER", "9000000123");
        send(get("/api/v1/partners/me"), rekha, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("NOT_APPLIED"))
                .andExpect(jsonPath("$.mobile").value("9000000123"))
                .andExpect(jsonPath("$.professional").value(nullValue()));
        send(get("/api/v1/partners/me"), null, null).andExpect(status().isUnauthorized());

        // The area is free text (any city), 2 to 60 characters.
        send(post("/api/v1/partners/applications"), rekha, APPLICATION.formatted("X", "Careful and quick."))
                .andExpect(status().isBadRequest());
        send(post("/api/v1/partners/applications"), rekha, "{\"name\":\"Rekha Iyer\"}")
                .andExpect(status().isBadRequest());
        String applied = body(send(post("/api/v1/partners/applications"), rekha,
                APPLICATION.formatted("indiranagar", "Careful and quick."))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("APPLIED"))
                .andExpect(jsonPath("$.appliedAt").value("2027-01-04T03:30:31Z"))
                .andExpect(jsonPath("$.professional.id").value(startsWith("pro-")))
                .andExpect(jsonPath("$.professional.locality").value("Indiranagar"))
                .andExpect(jsonPath("$.professional.mobile").value("9000000123"))
                .andExpect(jsonPath("$.professional.serviceRates.CLEANING").value(429))
                .andExpect(jsonPath("$.professional.reviewCount").value(0)));
        String maidId = JsonPath.read(applied, "$.professional.id");
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", not(hasItem(maidId))));
        send(get("/api/v1/partners/" + maidId + "/jobs"), rekha, null).andExpect(status().isOk());
        send(get("/api/v1/partners/pro-asha/payouts"), rekha, null).andExpect(status().isForbidden());

        String admin = signIn("ADMIN", "9000000095");
        send(get("/api/v1/admin/partners").param("status", "APPLIED"), admin, null)
                .andExpect(jsonPath("$[*].maidId", hasItem(maidId)));
        send(post("/api/v1/admin/partners/" + maidId + "/status"), admin,
                "{\"status\":\"REJECTED\",\"reason\":\"Add a reference we can call\"}").andExpect(status().isOk());
        send(get("/api/v1/partners/me"), rekha, null)
                .andExpect(jsonPath("$.stage").value("REJECTED"))
                .andExpect(jsonPath("$.note").value("Add a reference we can call"));

        send(post("/api/v1/partners/applications"), rekha,
                APPLICATION.formatted("Indiranagar", "Reference: my last employer, on request."))
                .andExpect(jsonPath("$.stage").value("APPLIED"))
                .andExpect(jsonPath("$.professional.id").value(maidId))
                .andExpect(jsonPath("$.professional.bio").value("Reference: my last employer, on request."))
                .andExpect(jsonPath("$.note").value(nullValue()));

        send(post("/api/v1/admin/partners/" + maidId + "/status"), admin, "{\"status\":\"APPROVED\"}")
                .andExpect(status().isOk());
        send(get("/api/v1/partners/me"), rekha, null).andExpect(jsonPath("$.stage").value("APPROVED"));
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", hasItem(maidId)));
        send(post("/api/v1/partners/applications"), rekha, APPLICATION.formatted("Indiranagar", "Again"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_APPROVED"));
    }

    @Test
    void earningsArePaidOutOnceAndAccountDeletionWaitsForThem() throws Exception {
        String asha = signIn("PARTNER", "9000000001");
        // A visit 10 minutes from now, paid by UPI; accepted, started with the customer's code and done.
        String id = JsonPath.read(body(send(post("/api/v1/bookings"), null, """
                {"maidId":"pro-asha","customerId":"cust-9000000501","type":"SCHEDULED","service":"CLEANING",
                 "start":"2027-01-04T09:10:00+05:30","end":"2027-01-04T10:10:00+05:30",
                 "customer":{"name":"Demo Customer","mobile":"9000000501","address":"Flat 2, Test Road"}}""")
                .andExpect(status().isCreated())), "$.id");
        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", "pay-joining-1"), null,
                "{\"method\":\"UPI\",\"details\":{\"vpa\":\"maidondemand.demo@okbank\"}}").andExpect(status().isCreated());
        String accepted = body(send(post("/api/v1/bookings/" + id + "/acceptance"), asha, null).andExpect(status().isOk()));
        String visit = "/api/v1/bookings/" + id + "/occurrences/" + JsonPath.read(accepted, "$.occurrences[0].id");
        // The professional never gets the code from the server: the customer reads it out at the door.
        assertThat((Object) JsonPath.read(accepted, "$.startCode")).isNull();
        String code = JsonPath.read(body(send(get("/api/v1/bookings/" + id), null, null)), "$.startCode");
        send(post(visit + "/start"), asha, "{\"code\":\"%s\"}".formatted(code))
                .andExpect(status().isOk());
        send(get("/api/v1/me/deletion"), asha, null)
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0].code").value("UPCOMING_VISITS"));
        send(post(visit + "/complete"), asha, null).andExpect(status().isOk());

        send(get("/api/v1/partners/pro-asha/payouts"), asha, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.earned").value(359.2))
                .andExpect(jsonPath("$.paidOut").value(0))
                .andExpect(jsonPath("$.available").value(359.2))
                .andExpect(jsonPath("$.minimum").value(100))
                .andExpect(jsonPath("$.commissionPercent").value(20))
                .andExpect(jsonPath("$.lines[0].kind").value("VISIT"))
                .andExpect(jsonPath("$.lines[0].service").value("CLEANING"))
                .andExpect(jsonPath("$.lines[0].paid").value(449.0))
                .andExpect(jsonPath("$.lines[0].commission").value(89.8))
                .andExpect(jsonPath("$.lines[0].amount").value(359.2));
        send(get("/api/v1/me/deletion"), asha, null)
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0].code").value("UNPAID_EARNINGS"))
                .andExpect(jsonPath("$.blockers[0].message").value("Withdraw your ₹359.2 of earnings first"));
        send(delete("/api/v1/me"), asha, "{\"confirm\":\"DELETE\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DELETION_BLOCKED"));

        String payouts = "/api/v1/partners/pro-asha/payouts";
        // Payouts go to a UPI ID: none yet, so nothing can be withdrawn.
        send(post(payouts).header("Idempotency-Key", "out-0"), asha, "{\"amount\":300}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("UPI_ID_MISSING"));
        send(put("/api/v1/partners/pro-asha/upi"), asha, "{\"upiId\":\"not a upi\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.upiId").value("Enter a UPI ID like name@bank"));
        // Only Asha sets where Asha's payouts go.
        send(put("/api/v1/partners/pro-asha/upi"), signIn("PARTNER", "9000000002"), "{\"upiId\":\"lakshmi@okbank\"}")
                .andExpect(status().isForbidden());
        send(put("/api/v1/partners/pro-asha/upi"), asha, "{\"upiId\":\" Asha.K@OKBank \"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.upiId").value("asha.k@okbank"));
        send(get(payouts), asha, null).andExpect(jsonPath("$.payTo").value("asha.k@okbank"));
        send(post(payouts), asha, "{\"amount\":50}").andExpect(status().isBadRequest());
        send(post(payouts).header("Idempotency-Key", "out-1"), asha, "{\"amount\":50}")
                .andExpect(status().isBadRequest());
        send(post(payouts).header("Idempotency-Key", "out-1"), asha, "{\"amount\":400}")
                .andExpect(status().isBadRequest());
        send(post(payouts).header("Idempotency-Key", "out-1"), asha, "{\"amount\":300}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paidOut").value(300.0))
                .andExpect(jsonPath("$.available").value(59.2))
                .andExpect(jsonPath("$.lines[0].kind").value("PAYOUT"))
                .andExpect(jsonPath("$.lines[0].amount").value(-300.0))
                .andExpect(jsonPath("$.lines[0].note").value("Sent to asha.k@okbank (simulated)"));
        // The same key again sends nothing more; what's left (under ₹100) can go in one payout.
        send(post(payouts).header("Idempotency-Key", "out-1"), asha, "{\"amount\":300}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.available").value(59.2));
        send(post(payouts).header("Idempotency-Key", "out-2"), asha, "{\"amount\":59.20}")
                .andExpect(jsonPath("$.available").value(0));

        send(get("/api/v1/me/deletion"), asha, null).andExpect(jsonPath("$.allowed").value(true));
        send(delete("/api/v1/me"), asha, "{\"confirm\":\"DELETE\"}").andExpect(status().isOk());
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", not(hasItem("pro-asha"))));
    }
}
