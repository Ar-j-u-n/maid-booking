package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Rate limits over HTTP, with tiny limits: three city lookups a minute per address, three calls a minute per account.
 * Each test uses its own addresses, so they don't share allowances.
 */
@SpringBootTest(properties = {
        "rate-limit.enabled=true",
        "rate-limit.rules[0].name=sign-in",
        "rate-limit.rules[0].paths[0]=/api/v1/auth/**",
        "rate-limit.rules[0].per-address=50",
        "rate-limit.rules[1].name=lookups",
        "rate-limit.rules[1].paths[0]=/api/v1/cities/**",
        "rate-limit.rules[1].paths[1]=/api/v1/cities",
        "rate-limit.rules[1].per-address=3",
        "rate-limit.rules[1].window=1m",
        "rate-limit.rules[2].name=everything",
        "rate-limit.rules[2].paths[0]=/api/**",
        "rate-limit.rules[2].per-address=1000",
        "rate-limit.rules[2].per-account=3",
        "rate-limit.rules[2].window=1m"})
@AutoConfigureMockMvc
@DirtiesContext
class RateLimitTest {

    @Autowired
    MockMvc mvc;

    private static MockHttpServletRequestBuilder from(String address, MockHttpServletRequestBuilder request) {
        return request.with(r -> {
            r.setRemoteAddr(address);
            return r;
        });
    }

    @Test
    void aPublicLookupPastItsLimitIsRefusedWithRetryAfterAndTheUsualBody() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(from("10.1.0.1", get("/api/v1/cities"))).andExpect(status().isOk());
        }
        mvc.perform(from("10.1.0.1", get("/api/v1/cities")))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.title").value("Too many requests"))
                .andExpect(jsonPath("$.retryAfterSeconds").isNumber());
        // Another address has its own allowance, and other endpoints count under their own rule.
        mvc.perform(from("10.1.0.2", get("/api/v1/cities"))).andExpect(status().isOk());
        mvc.perform(from("10.1.0.1", get("/api/v1/catalogue").param("city", "bengaluru"))).andExpect(status().isOk());
    }

    @Test
    void aForwardedForHeaderIsIgnoredWithoutATrustedProxy() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(from("10.2.0.1", get("/api/v1/cities")).header("X-Forwarded-For", "203.0.113." + i))
                    .andExpect(status().isOk());
        }
        mvc.perform(from("10.2.0.1", get("/api/v1/cities")).header("X-Forwarded-For", "203.0.113.99"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void aSignedInAccountHasItsOwnLimitWhicheverNetworkItUses() throws Exception {
        String challenge = JsonPath.read(mvc.perform(from("10.3.0.1", post("/api/v1/auth/code"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"CUSTOMER\",\"mobile\":\"9000000311\"}"))
                .andReturn().getResponse().getContentAsString(), "$.challengeId");
        String token = JsonPath.read(mvc.perform(from("10.3.0.1", post("/api/v1/auth/verify"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + challenge + "\",\"code\":\"123456\"}"))
                .andReturn().getResponse().getContentAsString(), "$.token");

        for (int i = 0; i < 3; i++) {
            mvc.perform(from("10.3.1." + i, get("/api/v1/me")).header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk());
        }
        int refused = mvc.perform(from("10.3.1.9", get("/api/v1/me")).header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus();
        assertThat(refused).isEqualTo(429);
    }
}
