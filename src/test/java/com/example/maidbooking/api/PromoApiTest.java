package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.List;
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
 * Coupons, the Pass and weekly visits through the API: the demo coupons are offered, an admin sets one up, the
 * customer sees it on the bill and books with it; a Pass is bought once per key; four weekly visits are booked and
 * paid in one go. The clock starts at Monday 4 Jan 2027, 09:00 IST. Its own context, so its coupons stay here.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000096"})
@AutoConfigureMockMvc
@DirtiesContext
class PromoApiTest {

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

    private String address(String token) throws Exception {
        return JsonPath.read(body(send(post("/api/v1/me/addresses"), token, """
                {"label":"HOME","house":"Flat 4B","street":"12th Main","area":"Indiranagar","pincode":"560038"}""")
                .andExpect(status().isCreated())), "$.id");
    }

    private static String cart(String addressId, String extra) {
        return """
                {"addressId":%s,"city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30}],
                 "mode":"SCHEDULED","start":"2027-01-05T10:00:00+05:30","tip":0%s}"""
                .formatted(addressId == null ? "null" : "\"" + addressId + "\"", extra);
    }

    @Test
    void theDemoCouponsAreOfferedAndAnAdminSetsUpAnother() throws Exception {
        send(get("/api/v1/coupons"), null, null)
                .andExpect(status().isOk())
                // Signed out: only the ones open to everyone.
                .andExpect(jsonPath("$[*].code", hasItem("CLEAN100")))
                .andExpect(jsonPath("$[*].code", not(hasItem("WELCOME50"))));
        String customer = signIn("CUSTOMER", "9822200301");
        send(get("/api/v1/coupons"), customer, null)
                .andExpect(jsonPath("$[*].code", hasItem("WELCOME50")))
                .andExpect(jsonPath("$[?(@.code=='WELCOME50')].conditions")
                        .value(hasItem("Up to ₹150 off. First visit only.")));

        send(put("/api/v1/admin/coupons/FIVE"), customer, "{}").andExpect(status().isForbidden());
        String admin = signIn("ADMIN", "9000000096");
        send(put("/api/v1/admin/coupons/five"), admin, """
                {"title":"₹5 off","description":"","kind":"FLAT","amount":0,"minOrder":0,"perCustomer":1,
                 "active":true}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").value("A flat amount must be ₹1 to ₹5,000"));
        send(put("/api/v1/admin/coupons/five"), admin, """
                {"title":"₹5 off","description":"","kind":"FLAT","amount":5,"minOrder":0,"perCustomer":1,
                 "active":true}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.coupon.code").value("FIVE"))
                .andExpect(jsonPath("$.used").value(0));

        String home = address(customer);
        send(post("/api/v1/cart/quote"), customer, cart(null, ",\"coupon\":\"FIVE\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.promo.coupon").value("FIVE"))
                .andExpect(jsonPath("$.lines[1].label").value("Coupon FIVE"))
                .andExpect(jsonPath("$.lines[1].value").value("-₹5"));
        send(post("/api/v1/cart/bookings"), customer, cart(home, ",\"coupon\":\"FIVE\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.occurrences[0].discountLabel").value("Coupon FIVE"))
                .andExpect(jsonPath("$.occurrences[0].discount").value(5.25));
        send(get("/api/v1/admin/coupons"), admin, null)
                .andExpect(jsonPath("$[?(@.coupon.code=='FIVE')].used").value(hasItem(1)));
        // Once per customer: a second booking with it is a form error on the coupon.
        send(post("/api/v1/cart/bookings"), customer, cart(home, ",\"coupon\":\"FIVE\""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.coupon").value("You've already used FIVE."));
    }

    @Test
    void aPassIsBoughtOncePerKeyAndPaysTheServices() throws Exception {
        send(get("/api/v1/pass"), null, null).andExpect(status().isUnauthorized());
        String customer = signIn("CUSTOMER", "9822200302");
        send(get("/api/v1/pass"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(165))
                .andExpect(jsonPath("$.visits").value(3))
                .andExpect(jsonPath("$.current").doesNotExist());

        String buy = """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""";
        send(post("/api/v1/pass").header("Idempotency-Key", "pass-1"), customer, buy)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.current.visitsLeft").value(3))
                .andExpect(jsonPath("$.caption").value("3 visits left, until 3 Feb"));
        send(post("/api/v1/pass").header("Idempotency-Key", "pass-1"), customer, buy)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));
        send(post("/api/v1/pass").header("Idempotency-Key", "pass-2"), customer, buy)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PASS_ALREADY_ACTIVE"));

        send(post("/api/v1/cart/quote"), customer, cart(null, ",\"usePass\":true"))
                .andExpect(jsonPath("$.promo.pass.applied").value(true))
                .andExpect(jsonPath("$.total.paise").value(525));
    }

    @Test
    void fourWeeklyVisitsAreBookedAndPaidInOneGo() throws Exception {
        String customer = signIn("CUSTOMER", "9822200303");
        String home = address(customer);
        send(post("/api/v1/cart/quote"), customer, cart(null, ",\"repeat\":4"))
                .andExpect(jsonPath("$.repeat.visits").value(4))
                .andExpect(jsonPath("$.repeat.options[*].visits", contains(1, 2, 4, 8)))
                .andExpect(jsonPath("$.total.label").value("To pay for 4 visits"));

        String booking = body(send(post("/api/v1/cart/bookings"), customer, cart(home, ",\"repeat\":4"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("RECURRING"))
                .andExpect(jsonPath("$.occurrences", hasSize(4))));
        String id = JsonPath.read(booking, "$.id");

        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", "weekly-pay"), customer, """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""")
                .andExpect(status().isCreated());
        String paid = body(send(get("/api/v1/bookings/" + id), customer, null)
                .andExpect(jsonPath("$.status").value("CONFIRMED")));
        List<String> statuses = JsonPath.read(paid, "$.occurrences[*].status");
        assertThat(statuses).containsOnly("CONFIRMED");
    }
}
