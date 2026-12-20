package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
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
 * The admin portal's API, in demo mode ({@code auth.enforce=false}): even then every admin route needs an
 * admin's token. Its own context; the catalogue is seeded with two applicants (pro-nisha, pro-deepa). The clock
 * is Monday 4 Jan 2027, 09:00 IST. Each test uses its own professionals and customers.
 */
@SpringBootTest(properties = {"auth.enforce=false", "auth.admin-mobiles=9000000096"})
@AutoConfigureMockMvc
class AdminApiTest {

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

    /** Codes can be asked for once per 30 seconds and the clock stands still, so the admin signs in once. */
    private static String adminToken;

    private String admin() throws Exception {
        if (adminToken == null) {
            adminToken = signIn("ADMIN", "9000000096");
        }
        return adminToken;
    }

    private String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    @Test
    void adminRoutesNeedAnAdminEvenInDemoMode() throws Exception {
        send(get("/api/v1/admin/dashboard"), null, null).andExpect(status().isUnauthorized());
        send(get("/api/v1/admin/dashboard"), signIn("CUSTOMER", "9845044401"), null).andExpect(status().isForbidden());
        send(get("/api/v1/admin/dashboard"), admin(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.day").value("2027-01-04"))
                .andExpect(jsonPath("$.partnersApproved").exists())
                .andExpect(jsonPath("$.visitsToday.upcoming").exists());
    }

    @Test
    void applicantsWaitForReviewAndOnlyApprovedProfessionalsAreListed() throws Exception {
        String admin = admin();
        send(get("/api/v1/admin/partners").param("status", "APPLIED"), admin, null)
                .andExpect(jsonPath("$[*].maidId", hasItem("pro-nisha")))
                .andExpect(jsonPath("$[*].maidId", hasItem("pro-deepa")));
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", not(hasItem("pro-nisha"))));

        send(post("/api/v1/admin/partners/pro-nisha/status"), admin, "{\"status\":\"APPROVED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.status").value("APPROVED"))
                .andExpect(jsonPath("$.profile.mobile").value("9000000010"));
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", hasItem("pro-nisha")));

        send(post("/api/v1/admin/partners/pro-deepa/status"), admin, "{\"status\":\"REJECTED\"}")
                .andExpect(status().isBadRequest());
        send(post("/api/v1/admin/partners/pro-deepa/status"), admin,
                "{\"status\":\"REJECTED\",\"reason\":\"Couldn't verify her ID\"}")
                .andExpect(jsonPath("$.summary.status").value("REJECTED"));
        send(post("/api/v1/admin/partners/pro-deepa/status"), admin, "{\"status\":\"SUSPENDED\",\"reason\":\"x\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PARTNER_STATUS"));
        send(get("/api/v1/admin/audit").param("targetId", "pro-deepa"), admin, null)
                .andExpect(jsonPath("$[0].action").value("PARTNER_REJECTED"))
                .andExpect(jsonPath("$[0].detail.reason").value("Couldn't verify her ID"));
    }

    @Test
    void anAdminSuspendsReinstatesEditsAndDeletesAProfessional() throws Exception {
        String admin = admin();
        send(post("/api/v1/admin/partners/pro-ravi/status"), admin,
                "{\"status\":\"SUSPENDED\",\"reason\":\"Missed three visits\"}")
                .andExpect(jsonPath("$.summary.status").value("SUSPENDED"));
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", not(hasItem("pro-ravi"))));
        send(post("/api/v1/auth/code"), null, "{\"role\":\"PARTNER\",\"mobile\":\"9000000005\"}")
                .andExpect(status().isForbidden());
        send(post("/api/v1/admin/partners/pro-ravi/status"), admin, "{\"status\":\"APPROVED\"}")
                .andExpect(jsonPath("$.summary.status").value("APPROVED"));
        send(get("/api/v1/admin/audit").param("targetId", "pro-ravi"), admin, null)
                .andExpect(jsonPath("$[0].action").value("PARTNER_REINSTATED"));

        send(patch("/api/v1/admin/partners/pro-geetha"), admin,
                "{\"bio\":\"Detail-focused cleaning for elder-friendly homes.\",\"experienceYears\":8}")
                .andExpect(jsonPath("$.profile.bio").value("Detail-focused cleaning for elder-friendly homes."))
                .andExpect(jsonPath("$.profile.experienceYears").value(8))
                .andExpect(jsonPath("$.profile.name").value("Geetha Pillai"));

        send(get("/api/v1/admin/partners/pro-prakash/deletion"), admin, null)
                .andExpect(jsonPath("$.allowed").value(true));
        send(delete("/api/v1/admin/partners/pro-prakash"), admin, "{\"confirm\":\"DELETE\"}")
                .andExpect(status().isBadRequest());
        send(delete("/api/v1/admin/partners/pro-prakash"), admin, "{\"confirm\":\"DELETE\",\"reason\":\"Asked us to\"}")
                .andExpect(jsonPath("$.summary.status").value("DELETED"))
                .andExpect(jsonPath("$.profile.name").value("Former professional"))
                .andExpect(jsonPath("$.profile.mobile").doesNotExist());
    }

    @Test
    void anAdminFindsABookingNotesItReassignsItAndCancelsItWithARefund() throws Exception {
        String admin = admin();
        String customer = signIn("CUSTOMER", "9845044402");
        String booking = JsonPath.read(body(send(post("/api/v1/bookings").header("Idempotency-Key", "admin-b1"),
                customer, """
                        {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                         "start":"2027-01-07T10:00:00+05:30","end":"2027-01-07T11:00:00+05:30",
                         "customer":{"name":"Demo Customer","mobile":"9845044402","address":"Flat 2, Test Road"}}""")
                .andExpect(status().isCreated())), "$.id");
        send(post("/api/v1/bookings/" + booking + "/payments").header("Idempotency-Key", "admin-p1"), customer, """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""").andExpect(status().isCreated());

        send(get("/api/v1/admin/bookings").param("q", "demo customer").param("day", "2027-01-07"), admin, null)
                .andExpect(jsonPath("$[*].id", hasItem(booking)));
        send(get("/api/v1/admin/bookings").param("q", "9845044402"), admin, null)
                .andExpect(jsonPath("$[0].id").value(booking))
                .andExpect(jsonPath("$[0].maidName").value("Asha Nair"))
                .andExpect(jsonPath("$[0].status").value("CONFIRMED"));

        send(post("/api/v1/admin/bookings/" + booking + "/notes"), admin,
                "{\"note\":\"Customer asked for eco-friendly supplies\"}")
                .andExpect(jsonPath("$.history[0].action").value("BOOKING_NOTE"))
                .andExpect(jsonPath("$.history[0].detail.note").value("Customer asked for eco-friendly supplies"));

        // Support finds the booking by the reference the customer reads out, and names it the same way.
        String reference = "#" + booking.replace("-", "").substring(0, 8).toUpperCase();
        send(get("/api/v1/admin/bookings").param("q", reference.toLowerCase()), admin, null)
                .andExpect(jsonPath("$[*].id", hasItem(booking)))
                .andExpect(jsonPath("$[0].reference").value(reference));
        send(get("/api/v1/admin/audit").param("targetId", booking), admin, null)
                .andExpect(jsonPath("$[0].action").value("BOOKING_NOTE"))
                .andExpect(jsonPath("$[0].targetId").value(booking))
                .andExpect(jsonPath("$[0].reference").value(reference));

        send(post("/api/v1/admin/bookings/" + booking + "/reassignment"), admin,
                "{\"maidId\":\"pro-farida\",\"reason\":\"Asha is unwell\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SERVICE_NOT_OFFERED"));
        send(post("/api/v1/admin/bookings/" + booking + "/reassignment"), admin,
                "{\"maidId\":\"pro-lakshmi\",\"reason\":\"Asha is unwell\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.maidId").value("pro-lakshmi"))
                .andExpect(jsonPath("$.booking.partnerDecision").value("PENDING"))
                .andExpect(jsonPath("$.customerName").value("Demo Customer"))
                .andExpect(jsonPath("$.history[0].action").value("BOOKING_REASSIGNED"));

        send(post("/api/v1/admin/bookings/" + booking + "/cancellations"), admin, "{}")
                .andExpect(status().isBadRequest());
        send(post("/api/v1/admin/bookings/" + booking + "/cancellations"), admin,
                "{\"reason\":\"No professional free after all\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRefunded").value(449.00))
                .andExpect(jsonPath("$.booking.status").value("CANCELLED"));
    }

    @Test
    void anAdminEditsSuspendsReactivatesAndDeletesACustomer() throws Exception {
        String admin = admin();
        String customer = signIn("CUSTOMER", "9845044403");
        String id = JsonPath.read(body(send(get("/api/v1/me"), customer, null)), "$.id");

        send(get("/api/v1/admin/customers").param("q", "98450 44403"), admin, null)
                .andExpect(jsonPath("$[0].accountId").value(id));
        send(patch("/api/v1/admin/customers/" + id), admin, "{\"name\":\"Demo Customer\"}")
                .andExpect(jsonPath("$.account.name").value("Demo Customer"))
                .andExpect(jsonPath("$.wallet.total").value(0));

        send(post("/api/v1/admin/accounts/" + id + "/status"), admin, "{\"status\":\"SUSPENDED\"}")
                .andExpect(status().isBadRequest());
        send(post("/api/v1/admin/accounts/" + id + "/status"), admin,
                "{\"status\":\"SUSPENDED\",\"reason\":\"Abusive to a professional\"}")
                .andExpect(jsonPath("$.status").value("SUSPENDED"));
        send(get("/api/v1/me"), customer, null).andExpect(status().isUnauthorized());
        send(post("/api/v1/auth/code"), null, "{\"role\":\"CUSTOMER\",\"mobile\":\"9845044403\"}")
                .andExpect(status().isForbidden());
        send(post("/api/v1/admin/accounts/" + id + "/status"), admin, "{\"status\":\"ACTIVE\"}")
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        send(delete("/api/v1/admin/accounts/" + id), admin, "{\"confirm\":\"DELETE\",\"reason\":\"Asked us to\"}")
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.mobile").doesNotExist());
        send(get("/api/v1/admin/customers").param("q", "9845044403"), admin, null)
                .andExpect(jsonPath("$[*].accountId", not(hasItem(id))));
    }
}
