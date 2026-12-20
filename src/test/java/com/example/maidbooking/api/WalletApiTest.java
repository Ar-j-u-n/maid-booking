package com.example.maidbooking.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
 * The balance over HTTP with sign-in enforced: top-ups, paying from it, refunds into it, referral codes and
 * admin adjustments. Its own context and customers. The clock is Monday 4 Jan 2027, 09:00 IST; Asha (pro-asha)
 * charges ₹449 for an hour of cleaning; Thursday 7 Jan, 10:00 has no surcharge.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000097"})
@AutoConfigureMockMvc
class WalletApiTest {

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

    private String accountOf(String token) throws Exception {
        return JsonPath.read(send(get("/api/v1/wallet"), token, null).andReturn().getResponse().getContentAsString(),
                "$.accountId");
    }

    private ResultActions topUp(String token, String key, String body) throws Exception {
        return send(post("/api/v1/wallet/top-ups").header("Idempotency-Key", key), token, body);
    }

    private String bookThursday(String token, String key, String time) throws Exception {
        return JsonPath.read(send(post("/api/v1/bookings").header("Idempotency-Key", key), token, """
                        {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                         "start":"2027-01-07T%s:00+05:30","end":"2027-01-07T%s:00+05:30"}"""
                        .formatted(time, plusHour(time)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.occurrences[0].price").value(449.00))
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static String plusHour(String time) {
        int hour = Integer.parseInt(time.substring(0, 2)) + 1;
        return "%02d%s".formatted(hour, time.substring(2));
    }

    @Test
    void aCustomerTopsUpPaysFromTheBalanceAndGetsItBackOnCancelling() throws Exception {
        send(get("/api/v1/wallet"), null, null).andExpect(status().isUnauthorized());

        String meera = signIn("CUSTOMER", "9845033331");
        send(get("/api/v1/wallet"), meera, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.rules.topUpOptions[0]").value(250))
                .andExpect(jsonPath("$.rules.topUpBonusPercent").value(5));

        String upi = """
                {"amount":500,"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""";
        topUp(meera, "wallet-top-1", upi)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cash").value(500.00))
                .andExpect(jsonPath("$.bonus").value(25.00))
                .andExpect(jsonPath("$.total").value(525.00))
                .andExpect(jsonPath("$.nextExpiry.amount").value(25.00))
                .andExpect(jsonPath("$.entries[0].type").exists());
        topUp(meera, "wallet-top-1", upi)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.total").value(525.00));
        topUp(meera, "wallet-top-2", """
                {"amount":500,"method":"UPI","details":{"vpa":"decline@okbank"}}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAYMENT_DECLINED"));
        topUp(meera, "wallet-top-3", """
                {"amount":500,"method":"BALANCE"}""").andExpect(status().isBadRequest());
        topUp(meera, "wallet-top-4", """
                {"amount":50,"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""")
                .andExpect(status().isBadRequest());
        send(get("/api/v1/wallet"), meera, null).andExpect(jsonPath("$.total").value(525.00));

        // ₹449: the ₹25 bonus first, then ₹424 of cash.
        String booking = bookThursday(meera, "wallet-book-1", "10:00");
        send(post("/api/v1/bookings/" + booking + "/payments").header("Idempotency-Key", "wallet-pay-1"), meera, """
                {"method":"BALANCE"}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.method").value("BALANCE"));
        send(get("/api/v1/wallet"), meera, null)
                .andExpect(jsonPath("$.cash").value(76.00))
                .andExpect(jsonPath("$.bonus").value(0))
                .andExpect(jsonPath("$.total").value(76.00));

        // Three days' notice: all of it back, into the balance it came from.
        send(post("/api/v1/bookings/" + booking + "/cancellations"), meera, """
                {"scope":"SINGLE_OCCURRENCE"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRefunded").value(449.00));
        send(get("/api/v1/wallet"), meera, null)
                .andExpect(jsonPath("$.cash").value(500.00))
                .andExpect(jsonPath("$.bonus").value(25.00));
    }

    @Test
    void aCardRefundCanGoToTheBalanceInstead() throws Exception {
        String ravi = signIn("CUSTOMER", "9845033332");
        String booking = bookThursday(ravi, "wallet-book-2", "13:00");
        String payment = JsonPath.read(send(post("/api/v1/bookings/" + booking + "/payments")
                        .header("Idempotency-Key", "wallet-pay-2"), ravi, """
                {"method":"CARD","details":{"cardToken":"tok_visa_4242"}}""")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");

        send(post("/api/v1/bookings/" + booking + "/cancellations"), ravi, """
                {"scope":"SINGLE_OCCURRENCE","refundTo":"BALANCE"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRefunded").value(449.00));
        send(get("/api/v1/wallet"), ravi, null)
                .andExpect(jsonPath("$.cash").value(449.00))
                .andExpect(jsonPath("$.entries[0].type").value("REFUND"));
        send(get("/api/v1/payments/" + payment), ravi, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundedTo").value("BALANCE"));
    }

    @Test
    void aFriendsCodeGivesANewCustomerAWelcomeBonusOnce() throws Exception {
        String asker = signIn("CUSTOMER", "9845033333");
        send(get("/api/v1/wallet/referral"), asker, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unlocked").value(false))
                .andExpect(jsonPath("$.code").doesNotExist());

        // A confirmed visit unlocks a code to share.
        String booking = bookThursday(asker, "wallet-book-3", "15:00");
        send(post("/api/v1/bookings/" + booking + "/payments").header("Idempotency-Key", "wallet-pay-3"), asker, """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""").andExpect(status().isCreated());
        String code = JsonPath.read(send(get("/api/v1/wallet/referral"), asker, null)
                .andExpect(jsonPath("$.unlocked").value(true))
                .andExpect(jsonPath("$.referrerReward").value(100))
                .andExpect(jsonPath("$.refereeReward").value(50))
                .andReturn().getResponse().getContentAsString(), "$.code");

        send(post("/api/v1/wallet/referral"), asker, "{\"code\":\"%s\"}".formatted(code))
                .andExpect(status().isBadRequest());

        String friend = signIn("CUSTOMER", "9845033334");
        send(post("/api/v1/wallet/referral"), friend, "{\"code\":\"NOPE99\"}").andExpect(status().isBadRequest());
        send(post("/api/v1/wallet/referral"), friend, "{\"code\":\"%s\"}".formatted(code.toLowerCase()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bonus").value(50.00));
        send(post("/api/v1/wallet/referral"), friend, "{\"code\":\"%s\"}".formatted(code))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_REFERRED"));
        send(get("/api/v1/wallet/referral"), friend, null)
                .andExpect(jsonPath("$.joinedWith").value(code))
                .andExpect(jsonPath("$.canUseCode").value(false));
        send(get("/api/v1/wallet/referral"), asker, null)
                .andExpect(jsonPath("$.friendsJoined").value(1))
                .andExpect(jsonPath("$.friendsRewarded").value(0));
    }

    @Test
    void onlyAnAdminAdjustsABalanceAndMustSayWhy() throws Exception {
        String customer = signIn("CUSTOMER", "9845033335");
        String account = accountOf(customer);
        String adjustment = """
                {"bucket":"CASH","amount":120,"note":"Goodwill for a late visit"}""";

        send(post("/api/v1/admin/wallets/" + account + "/adjustments"), customer, adjustment)
                .andExpect(status().isForbidden());
        send(post("/api/v1/admin/wallets/" + account + "/adjustments"), null, adjustment)
                .andExpect(status().isUnauthorized());

        String admin = signIn("ADMIN", "9000000097");
        send(post("/api/v1/admin/wallets/" + account + "/adjustments"), admin, """
                {"bucket":"CASH","amount":120}""").andExpect(status().isBadRequest());
        send(post("/api/v1/admin/wallets/" + account + "/adjustments"), admin, """
                {"bucket":"CASH","amount":-1,"note":"Taking back too much"}""")
                .andExpect(status().isBadRequest());
        send(post("/api/v1/admin/wallets/" + account + "/adjustments"), admin, adjustment)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cash").value(120.00))
                .andExpect(jsonPath("$.entries[0].type").value("ADJUSTMENT"));

        send(get("/api/v1/admin/wallets/" + account), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(120.00));
        send(get("/api/v1/wallet?customerId=" + account), admin, null)
                .andExpect(jsonPath("$.accountId").value(account));
        send(get("/api/v1/admin/audit?targetId=" + account), admin, null)
                .andExpect(status().isOk());
    }
}
