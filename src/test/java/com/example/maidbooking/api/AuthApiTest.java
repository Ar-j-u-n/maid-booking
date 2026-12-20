package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Clock;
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
 * Sign-in with a code, roles, ownership, the audit log and account deletion, with sign-in enforced. The demo
 * catalogue is seeded (Asha signs in as 9000000001) and 9000000099 is the seeded admin. The context is shared,
 * so each test uses its own numbers and slots.
 */
@SpringBootTest(properties = "auth.enforce=true")
@AutoConfigureMockMvc
class AuthApiTest {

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
    Clock clock;

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private String requestCode(String role, String mobile) throws Exception {
        return JsonPath.read(send(post("/api/v1/auth/code"), null,
                        "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.challengeId");
    }

    /** Moves the clock past the resend wait, for numbers that sign in more than once. */
    private void waitToResend() {
        ((MutableClock) clock).advance(Duration.ofSeconds(31));
    }

    private String signIn(String role, String mobile) throws Exception {
        if (role.equals("ADMIN")) {
            waitToResend();
        }
        String challenge = requestCode(role, mobile);
        return JsonPath.read(send(post("/api/v1/auth/verify"), null,
                        "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    private String book(String token, String maidId, String start, String end, String key) throws Exception {
        String body = """
                {"maidId":"%s","customerId":"someone-else","type":"SCHEDULED","service":"CLEANING",
                 "start":"%s","end":"%s",
                 "customer":{"name":"Priya Sharma","mobile":"9876543210","address":"Flat 4B, 12th Main, Indiranagar"}}
                """.formatted(maidId, start, end);
        return JsonPath.read(send(post("/api/v1/bookings").header("Idempotency-Key", key), token, body)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void pay(String token, String bookingId, String key) throws Exception {
        send(post("/api/v1/bookings/" + bookingId + "/payments").header("Idempotency-Key", key), token, """
                {"method":"CARD","details":{"cardToken":"tok_visa_4242"}}""").andExpect(status().isCreated());
    }

    @Test
    void customerSignsInWithACodeAndEditsHerProfile() throws Exception {
        String challenge = requestCode("CUSTOMER", "+91 98450 11111");
        send(post("/api/v1/auth/verify"), null, "{\"challengeId\":\"%s\",\"code\":\"000000\"}".formatted(challenge))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OTP_WRONG"))
                .andExpect(jsonPath("$.detail").value("Wrong code: 4 tries left"));
        String token = JsonPath.read(send(post("/api/v1/auth/verify"), null,
                        "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newAccount").value(true))
                .andExpect(jsonPath("$.account.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.account.mobile").value("9845011111"))
                .andReturn().getResponse().getContentAsString(), "$.token");
        send(post("/api/v1/auth/verify"), null, "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OTP_USED"));

        send(patch("/api/v1/me"), token, "{\"name\":\"Priya Sharma\",\"email\":\"Priya@Example.com\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Priya Sharma"))
                .andExpect(jsonPath("$.email").value("priya@example.com"));
        send(get("/api/v1/me"), token, null)
                .andExpect(jsonPath("$.name").value("Priya Sharma"))
                .andExpect(jsonPath("$.professional").value(nullValue()));
    }

    @Test
    void codesAreRateLimited() throws Exception {
        requestCode("CUSTOMER", "9845022222");
        send(post("/api/v1/auth/code"), null, "{\"role\":\"CUSTOMER\",\"mobile\":\"9845022222\"}")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"));
        // Partners and customers are limited separately; any number can sign up as a partner.
        send(post("/api/v1/auth/code"), null, "{\"role\":\"PARTNER\",\"mobile\":\"9845022222\"}")
                .andExpect(status().isCreated());
        send(post("/api/v1/auth/code"), null, "{\"role\":\"ADMIN\",\"mobile\":\"9845022222\"}")
                .andExpect(status().isNotFound());
    }

    @Test
    void signInIsRequiredAndTokensAreChecked() throws Exception {
        send(post("/api/v1/bookings"), null, "{}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
        send(get("/api/v1/me"), null, null).andExpect(status().isUnauthorized());
        send(get("/api/v1/maids/pro-asha"), null, null).andExpect(status().isOk());
        send(post("/api/v1/partners/session"), null, "{\"mobile\":\"9000000001\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("USE_CODE_SIGN_IN"));

        String token = signIn("CUSTOMER", "9845033333");
        String forged = token.substring(0, token.length() - 3) + (token.endsWith("AAA") ? "BBB" : "AAA");
        send(get("/api/v1/me"), forged, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
        send(post("/api/v1/auth/sign-out"), token, null).andExpect(status().isNoContent());
        send(get("/api/v1/me"), token, null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SESSION_ENDED"));
    }

    @Test
    void customersSeeOnlyTheirOwnBookings() throws Exception {
        String priya = signIn("CUSTOMER", "9845044444");
        String rahul = signIn("CUSTOMER", "9845055555");
        String id = book(priya, "pro-lakshmi", "2027-01-05T10:00:00+05:30", "2027-01-05T11:00:00+05:30", "own-1");
        String priyaId = JsonPath.read(send(get("/api/v1/me"), priya, null).andReturn().getResponse()
                .getContentAsString(), "$.id");

        send(get("/api/v1/bookings/" + id), priya, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(priyaId));
        send(get("/api/v1/bookings/" + id), rahul, null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_YOURS"));
        send(post("/api/v1/bookings/" + id + "/cancellations"), rahul, "{\"scope\":\"SINGLE_OCCURRENCE\"}")
                .andExpect(status().isForbidden());
        send(get("/api/v1/bookings").param("customerId", priyaId), rahul, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem(id))));
        send(get("/api/v1/bookings"), priya, null).andExpect(jsonPath("$[*].id", hasItem(id)));
    }

    @Test
    void partnersActOnlyOnTheirOwnJobs() throws Exception {
        String customer = signIn("CUSTOMER", "9845066666");
        String forMeena = book(customer, "pro-meena", "2027-01-05T10:00:00+05:30", "2027-01-05T11:00:00+05:30",
                "meena-1");
        pay(customer, forMeena, "meena-pay-1");

        String asha = signIn("PARTNER", "9000000001");
        send(get("/api/v1/me"), asha, null)
                .andExpect(jsonPath("$.role").value("PARTNER"))
                .andExpect(jsonPath("$.professional.id").value("pro-asha"))
                .andExpect(jsonPath("$.professional.mobile").value("9000000001"));
        send(get("/api/v1/partners/pro-asha/jobs"), asha, null).andExpect(status().isOk());
        send(get("/api/v1/partners/pro-meena/jobs"), asha, null).andExpect(status().isForbidden());
        send(post("/api/v1/bookings/" + forMeena + "/acceptance"), asha, null).andExpect(status().isForbidden());
        send(put("/api/v1/maids/pro-meena/schedule"), asha, "{}").andExpect(status().isForbidden());

        send(post("/api/v1/bookings/" + forMeena + "/acceptance"), customer, null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WRONG_ROLE"));
        String meena = signIn("PARTNER", "9000000004");
        send(post("/api/v1/bookings/" + forMeena + "/acceptance"), meena, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.partnerDecision").value("ACCEPTED"));
    }

    @Test
    void adminsReadTheAuditLog() throws Exception {
        String customer = signIn("CUSTOMER", "9845077777");
        String id = book(customer, "pro-sunita", "2027-01-05T10:00:00+05:30", "2027-01-05T11:00:00+05:30",
                "audit-1");
        send(get("/api/v1/admin/audit"), customer, null).andExpect(status().isForbidden());

        String admin = signIn("ADMIN", "9000000099");
        send(get("/api/v1/admin/audit").param("targetId", id), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].action").value("BOOKING_CREATED"))
                .andExpect(jsonPath("$[0].actorRole").value("CUSTOMER"))
                .andExpect(jsonPath("$[0].detail.maidId").value("pro-sunita"));
        send(get("/api/v1/bookings/" + id), admin, null).andExpect(status().isOk());
        send(post("/api/v1/bookings/" + id + "/cancellations"), admin, "{\"scope\":\"SINGLE_OCCURRENCE\"}")
                .andExpect(status().isForbidden());
        send(get("/api/v1/me/deletion"), admin, null)
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0].code").value("LAST_ADMIN"));
    }

    @Test
    void customerDeletesHerAccountOnceNothingIsPending() throws Exception {
        String token = signIn("CUSTOMER", "9845088888");
        String id = book(token, "pro-kavya", "2027-01-05T10:00:00+05:30", "2027-01-05T11:00:00+05:30", "del-1");
        pay(token, id, "del-pay-1");

        send(get("/api/v1/me/deletion"), token, null)
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0].code").value("UPCOMING_VISITS"))
                .andExpect(jsonPath("$.blockers[0].count").value(1));
        send(delete("/api/v1/me"), token, "{\"confirm\":\"DELETE\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DELETION_BLOCKED"));

        send(post("/api/v1/bookings/" + id + "/cancellations").header("Idempotency-Key", "del-cancel-1"), token,
                "{\"scope\":\"SINGLE_OCCURRENCE\"}").andExpect(status().isOk());
        send(get("/api/v1/me/deletion"), token, null).andExpect(jsonPath("$.allowed").value(true));
        send(delete("/api/v1/me"), token, "{\"confirm\":\"delete me\"}").andExpect(status().isBadRequest());
        send(delete("/api/v1/me"), token, "{\"confirm\":\"DELETE\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELETED"))
                .andExpect(jsonPath("$.mobile").value(nullValue()));
        send(get("/api/v1/me"), token, null).andExpect(status().isUnauthorized());

        String admin = signIn("ADMIN", "9000000099");
        send(get("/api/v1/bookings/" + id), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customer").value(nullValue()));

        waitToResend();
        String challenge = requestCode("CUSTOMER", "9845088888");
        send(post("/api/v1/auth/verify"), null, "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                .andExpect(jsonPath("$.newAccount").value(true));
    }

    @Test
    void partnerDeletionTakesThemOffSearch() throws Exception {
        String prakash = signIn("PARTNER", "9000000008");
        send(get("/api/v1/me/deletion"), prakash, null).andExpect(jsonPath("$.allowed").value(true));
        send(delete("/api/v1/me"), prakash, "{\"confirm\":\"DELETE\"}").andExpect(status().isOk());

        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$[*].id", not(hasItem("pro-prakash"))));
        send(get("/api/v1/maids/pro-prakash"), null, null)
                .andExpect(jsonPath("$.name").value("Former professional"))
                .andExpect(jsonPath("$.bio").value(""));
        // The number is free again: it can sign up afresh, with no profile until it applies.
        waitToResend();
        String again = signIn("PARTNER", "9000000008");
        send(get("/api/v1/partners/me"), again, null)
                .andExpect(jsonPath("$.stage").value("NOT_APPLIED"))
                .andExpect(jsonPath("$.professional").value(nullValue()));
    }
}
