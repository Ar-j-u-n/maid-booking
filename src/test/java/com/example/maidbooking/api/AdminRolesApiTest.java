package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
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
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Admin roles: owners manage the admins; each role reaches only its own parts of the portal, on the server, whatever
 * the portal shows. The number in auth.admin-mobiles is an owner; the dev profile seeds one admin per other role.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000091"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AdminRolesApiTest {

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

    private String admin(String mobile) throws Exception {
        clock.advance(Duration.ofSeconds(31));
        String challenge = JsonPath.read(body(send(post("/api/v1/auth/code"), null,
                "{\"role\":\"ADMIN\",\"mobile\":\"%s\"}".formatted(mobile)).andExpect(status().isCreated())),
                "$.challengeId");
        return JsonPath.read(body(send(post("/api/v1/auth/verify"), null,
                "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge)).andExpect(status().isOk())),
                "$.token");
    }

    @Test
    void theOwnerAddsAdminsAndEachRoleReachesOnlyItsOwnAreas() throws Exception {
        String owner = admin("9000000091");
        send(get("/api/v1/admin/me"), owner, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("OWNER"))
                .andExpect(jsonPath("$.roleLabel").value("Owner"))
                .andExpect(jsonPath("$.areas.ADMINS").value("CHANGE"));
        // The dev profile's demo admins are listed with their roles.
        send(get("/api/v1/admin/admins"), owner, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.admins[?(@.mobile == '9000000082')].role").value(hasItem("FINANCE")))
                .andExpect(jsonPath("$.admins[?(@.mobile == '9000000091')].you").value(hasItem(true)))
                .andExpect(jsonPath("$.roles.length()").value(4));

        send(post("/api/v1/admin/admins"), owner, "{\"mobile\":\"98765 01111\",\"name\":\"Priya Nair\",\"role\":\"finance\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mobile").value("9876501111"))
                .andExpect(jsonPath("$.role").value("FINANCE"));
        send(post("/api/v1/admin/admins"), owner, "{\"mobile\":\"9876501111\",\"role\":\"SUPPORT\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_ADMIN"));
        send(post("/api/v1/admin/admins"), owner, "{\"mobile\":\"9876501112\",\"role\":\"BOSS\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.role").exists());
        String supportId = JsonPath.read(body(send(post("/api/v1/admin/admins"), owner,
                "{\"mobile\":\"9876501112\",\"role\":\"SUPPORT\"}").andExpect(status().isCreated())), "$.accountId");

        String finance = admin("9876501111");
        send(get("/api/v1/admin/me"), finance, null)
                .andExpect(jsonPath("$.role").value("FINANCE"))
                .andExpect(jsonPath("$.areas.COUPONS").value("CHANGE"))
                .andExpect(jsonPath("$.areas.PROFESSIONALS").value("READ"))
                .andExpect(jsonPath("$.areas.ADMINS").doesNotExist())
                .andExpect(jsonPath("$.areas.DOCUMENTS").doesNotExist());
        // Finance reads professionals but can't approve one, see their documents or the admin list.
        send(get("/api/v1/admin/partners"), finance, null).andExpect(status().isOk());
        send(post("/api/v1/admin/partners/pro-asha/status"), finance, "{\"status\":\"SUSPENDED\",\"reason\":\"x\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ROLE_NOT_ALLOWED"));
        send(get("/api/v1/admin/partners/pro-asha/papers"), finance, null).andExpect(status().isForbidden());
        send(get("/api/v1/admin/admins"), finance, null).andExpect(status().isForbidden());
        // ...and sets up coupons.
        send(put("/api/v1/admin/coupons/FIN10"), finance, """
                {"title":"₹10 off","kind":"FLAT","amount":10,"minOrder":0,"perCustomer":1,"active":true}""")
                .andExpect(status().isOk());

        // Support adds notes and cancels (here: an unknown booking, so the request got past the role check), but
        // changes nothing else.
        String support = admin("9876501112");
        send(post("/api/v1/admin/bookings/no-such-booking/notes"), support, "{\"note\":\"Called the customer\"}")
                .andExpect(status().isNotFound());
        send(put("/api/v1/admin/coupons/SUP10"), support, """
                {"title":"₹10 off","kind":"FLAT","amount":10,"minOrder":0,"perCustomer":1,"active":true}""")
                .andExpect(status().isForbidden());
        send(post("/api/v1/admin/bookings/no-such-booking/reassignment"), support, "{\"maidId\":\"pro-asha\",\"reason\":\"x\"}")
                .andExpect(status().isForbidden());

        // A new role takes effect on the next request.
        send(put("/api/v1/admin/admins/" + supportId + "/role"), owner, "{\"role\":\"OPERATIONS\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("OPERATIONS"));
        send(get("/api/v1/admin/partners/pro-asha/papers"), support, null).andExpect(status().isOk());

        // Removing an admin closes the account and ends their session.
        String financeId = JsonPath.read(body(send(get("/api/v1/admin/me"), finance, null)), "$.accountId");
        send(delete("/api/v1/admin/admins/" + financeId), owner, null).andExpect(status().isNoContent());
        send(get("/api/v1/admin/me"), finance, null).andExpect(status().isUnauthorized());
        send(get("/api/v1/admin/admins"), owner, null)
                .andExpect(jsonPath("$.admins[*].mobile", not(hasItem("9876501111"))));
        send(get("/api/v1/admin/audit").param("targetId", financeId), owner, null)
                .andExpect(jsonPath("$[*].action", hasItem("ADMIN_REMOVED")));
    }

    @Test
    void thereIsAlwaysAnOwnerAndNobodyRemovesThemselves() throws Exception {
        String owner = admin("9000000091");
        String ownerId = JsonPath.read(body(send(get("/api/v1/admin/me"), owner, null)), "$.accountId");
        send(put("/api/v1/admin/admins/" + ownerId + "/role"), owner, "{\"role\":\"SUPPORT\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_OWNER"));
        send(delete("/api/v1/admin/admins/" + ownerId), owner, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REMOVE_SELF"));

        // With a second owner, the first can step down.
        String secondId = JsonPath.read(body(send(post("/api/v1/admin/admins"), owner,
                "{\"mobile\":\"9876501113\",\"role\":\"OWNER\"}")), "$.accountId");
        send(put("/api/v1/admin/admins/" + ownerId + "/role"), owner, "{\"role\":\"OPERATIONS\"}")
                .andExpect(status().isOk());
        send(get("/api/v1/admin/admins"), owner, null).andExpect(status().isForbidden());
        String second = admin("9876501113");
        send(delete("/api/v1/admin/admins/" + ownerId), second, null).andExpect(status().isNoContent());
        send(delete("/api/v1/admin/admins/" + secondId), second, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REMOVE_SELF"));
    }

    @Test
    void customersAndProfessionalsNeverReachAdminRoutes() throws Exception {
        clock.advance(Duration.ofSeconds(31));
        String challenge = JsonPath.read(body(send(post("/api/v1/auth/code"), null,
                "{\"role\":\"CUSTOMER\",\"mobile\":\"9876501114\"}")), "$.challengeId");
        String customer = JsonPath.read(body(send(post("/api/v1/auth/verify"), null,
                "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))), "$.token");
        send(get("/api/v1/admin/me"), customer, null).andExpect(status().isForbidden());
        send(get("/api/v1/admin/admins"), null, null).andExpect(status().isUnauthorized());
    }
}
