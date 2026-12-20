package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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
 * Gift cards, favourites, ratings and deleting an account through the API: who may call what, the codes for what
 * can't be done, and Money that blocks a delete until it is spent. Clock: Monday 4 Jan 2027, 09:00 IST.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000095"})
@AutoConfigureMockMvc
@DirtiesContext
class RelationshipApiTest {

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

    private static final String UPI = "\"method\":\"UPI\",\"details\":{\"vpa\":\"maidondemand.demo@okbank\"}";

    @Test
    void aGiftCardIsBoughtOnceAndItsMoneyBlocksDeletingTheAccountUntilSpent() throws Exception {
        String buyer = signIn("CUSTOMER", "9822200401");
        String friend = signIn("CUSTOMER", "9822200402");
        send(get("/api/v1/gift-cards"), buyer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.terms.amounts", hasItem(500)))
                .andExpect(jsonPath("$.cards", hasSize(0)));

        String bought = body(send(post("/api/v1/gift-cards").header("Idempotency-Key", "gift-api-1"), buyer,
                "{\"amount\":500," + UPI + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(matchesPattern("[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}"))));
        String code = JsonPath.read(bought, "$.code");
        send(post("/api/v1/gift-cards").header("Idempotency-Key", "gift-api-1"), buyer, "{\"amount\":500," + UPI + "}")
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.code").value(code));
        send(post("/api/v1/gift-cards").header("Idempotency-Key", "gift-api-2"), buyer, "{\"amount\":300," + UPI + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.amount").value("Pick one of the amounts shown"));

        send(post("/api/v1/gift-cards/redeem"), friend, "{\"code\":\"NOPE-NOPE-NOPE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.code").value("We don't know this code. Check it and try again."));
        send(post("/api/v1/gift-cards/redeem"), friend, "{\"code\":\"" + code + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cash").value(500.0));
        send(post("/api/v1/gift-cards/redeem"), buyer, "{\"code\":\"" + code + "\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("GIFT_CARD_USED"));
        send(get("/api/v1/wallet"), friend, null)
                .andExpect(jsonPath("$.entries[0].type").value("GIFT_CARD"));

        send(get("/api/v1/me/deletion"), friend, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.blockers[0].code").value("MONEY_BALANCE"));
        send(delete("/api/v1/me"), friend, "{\"confirm\":\"DELETE\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DELETION_BLOCKED"));
        send(get("/api/v1/me/deletion"), buyer, null).andExpect(jsonPath("$.allowed").value(true));

        String admin = signIn("ADMIN", "9000000095");
        send(get("/api/v1/admin/gift-cards"), friend, null).andExpect(status().isForbidden());
        String listed = body(send(get("/api/v1/admin/gift-cards"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].lastFour").value(code.substring(10)))
                .andExpect(jsonPath("$[0].state").value("USED")));
        org.assertj.core.api.Assertions.assertThat(listed).doesNotContain(code);
    }

    @Test
    void favouritesAndRatingsNeedAVisitAndEachSideCallsOnlyItsOwn() throws Exception {
        String customer = signIn("CUSTOMER", "9822200403");
        send(get("/api/v1/me/favourites"), customer, null).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        send(put("/api/v1/me/favourites/pro-asha"), customer, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_YOUR_PROFESSIONAL"));
        send(get("/api/v1/me/ratings/pending"), customer, null)
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));

        String address = JsonPath.read(body(send(post("/api/v1/me/addresses"), customer, """
                {"label":"HOME","house":"Flat 4B","street":"12th Main","area":"Indiranagar","pincode":"560038"}""")
                .andExpect(status().isCreated())), "$.id");
        String booked = body(send(post("/api/v1/cart/bookings"), customer, """
                {"addressId":"%s","city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30}],
                 "mode":"SCHEDULED","start":"2027-01-05T10:00:00+05:30","tip":0}""".formatted(address))
                .andExpect(status().isCreated()));
        String bookingId = JsonPath.read(booked, "$.id");
        String visit = JsonPath.read(booked, "$.occurrences[0].id");
        String maidId = JsonPath.read(booked, "$.maidId");

        send(post("/api/v1/bookings/" + bookingId + "/occurrences/" + visit + "/rating"), customer,
                "{\"stars\":5}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_NOT_COMPLETED"));
        send(get("/api/v1/bookings/" + bookingId + "/rating"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tagOptions", hasItem("On time")))
                .andExpect(jsonPath("$.visits", hasSize(0)));
        send(post("/api/v1/bookings/" + bookingId + "/occurrences/" + visit + "/household-rating"), customer,
                "{\"stars\":5}").andExpect(status().isForbidden());

        String other = signIn("CUSTOMER", "9822200404");
        send(get("/api/v1/bookings/" + bookingId + "/rating"), other, null).andExpect(status().isForbidden());

        // The quote says whether the professional asked for is free.
        send(post("/api/v1/cart/quote"), customer, """
                {"city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30}],"mode":"SCHEDULED",
                 "start":"2027-01-05T10:00:00+05:30","tip":0,"preferredMaidId":"%s"}""".formatted(maidId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferred.maidId").value(maidId))
                .andExpect(jsonPath("$.preferred.free").value(false));

        String admin = signIn("ADMIN", "9000000095");
        send(get("/api/v1/admin/customers/acc-none/household-ratings"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(0));
    }
}
