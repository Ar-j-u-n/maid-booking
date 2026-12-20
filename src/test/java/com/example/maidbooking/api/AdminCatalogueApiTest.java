package com.example.maidbooking.api;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The catalogue editor's API: admins change a service's prices, add one, stop selling one and set city prices; the
 * apps see each change at once. Its own context (its own admin number), so the versions it publishes stay here.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000097"})
@AutoConfigureMockMvc
@DirtiesContext
class AdminCatalogueApiTest {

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

    private static String mopping(int base, String note, int price, boolean hidden) {
        return """
                {"baseVersion":%d,"note":"%s","name":"Sweeping & Mopping","category":"cleaning","skill":"CLEANING",
                 "image":"/media/task_mopping.jpg","badge":null,"summary":"Floors swept and mopped",
                 "durations":[{"minutes":30,"price":%d,"mrp":125},{"minutes":60,"price":79,"mrp":250}],
                 "defaultMinutes":30,"included":["All rooms"],"excluded":[],"hidden":%b}"""
                .formatted(base, note, price, hidden);
    }

    @Test
    void anAdminChangesThePriceAddsAServiceStopsSellingOneAndSetsCityPrices() throws Exception {
        send(get("/api/v1/admin/catalogue"), null, null).andExpect(status().isUnauthorized());
        send(get("/api/v1/admin/catalogue"), signIn("CUSTOMER", "9845044444"), null).andExpect(status().isForbidden());
        String admin = signIn("ADMIN", "9000000097");

        send(get("/api/v1/admin/catalogue"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.images", hasItem("/media/task_mopping.jpg")))
                .andExpect(jsonPath("$.skills[0].id").value("CLEANING"))
                .andExpect(jsonPath("$.services", hasSize(19)));

        // A new price: the apps see it at once.
        send(put("/api/v1/admin/catalogue/services/sweeping-mopping"), admin, mopping(1, "Festive offer", 39, false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.services[0].durations", hasSize(2)))
                .andExpect(jsonPath("$.services[0].rating").isNumber()); // kept from before
        send(get("/api/v1/catalogue?city=bengaluru"), null, null)
                .andExpect(jsonPath("$.services[0].durations[0].priceLabel").value("₹39"));

        // Started from version 1, after version 2 was published: refused.
        send(put("/api/v1/admin/catalogue/services/sweeping-mopping"), admin, mopping(1, "Stale", 45, false))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CATALOGUE_CHANGED"));

        // A new service, with one of the catalogue's pictures.
        send(put("/api/v1/admin/catalogue/services/deep-cleaning"), admin, """
                {"baseVersion":2,"note":"New service","name":"Deep cleaning","category":"cleaning","skill":"CLEANING",
                 "image":"/media/task_kitchen.jpg","summary":"Top to bottom","defaultMinutes":120,
                 "durations":[{"minutes":120,"price":499,"mrp":799}],"hidden":false}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.services[19].id").value("deep-cleaning"));
        send(put("/api/v1/admin/catalogue/services/bad-picture"), admin, """
                {"baseVersion":3,"note":"x","name":"X","category":"cleaning","skill":"CLEANING",
                 "image":"https://example.com/x.jpg","durations":[{"minutes":30,"price":1}],"hidden":false}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.image").value("Pick one of the catalogue's pictures"));

        // Stop selling: gone for customers, and a cart with it says so.
        send(put("/api/v1/admin/catalogue/services/sweeping-mopping"), admin, mopping(3, "Paused", 39, true))
                .andExpect(status().isOk());
        send(get("/api/v1/catalogue?city=bengaluru"), null, null)
                .andExpect(jsonPath("$.services[*].id", not(hasItem("sweeping-mopping"))))
                .andExpect(jsonPath("$.services[*].pairsWith[*]", not(hasItem("sweeping-mopping"))));
        send(post("/api/v1/cart/quote"), null, """
                {"city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30}],"mode":"INSTANT","tip":0}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['items[0].serviceId']").value("This service isn't offered any more: remove it to continue"));

        // City prices: Pune at 0.8 of the base price.
        send(put("/api/v1/admin/catalogue/prices"), admin, """
                {"baseVersion":4,"note":"Pune launch prices","defaultPriceFactor":0.9,"priceFactors":{"pune":0.8,"mumbai":1.0}}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priceFactors.pune").value(0.8));
        send(get("/api/v1/catalogue?city=pune"), null, null)
                .andExpect(jsonPath("$.services[?(@.id=='deep-cleaning')].durations[0].priceLabel").value(hasItem("₹399")));
        send(put("/api/v1/admin/catalogue/prices"), admin, """
                {"baseVersion":5,"note":"x","defaultPriceFactor":0.9,"priceFactors":{"atlantis":1.0}}""")
                .andExpect(status().isBadRequest());

        send(get("/api/v1/admin/catalogue/versions"), admin, null)
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[0].note").value("Pune launch prices"))
                .andExpect(jsonPath("$[4].createdBy").value("system"));
    }
}
