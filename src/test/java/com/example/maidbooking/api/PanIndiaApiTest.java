package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.port.AddressRepository;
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
 * Pan-India: the city list, finding a place's city, the waitlist, city-wide search, customers' saved addresses,
 * joining in another city and the admin's city tools. Sign-in is enforced, so the public routes are shown to
 * work without a token. The clock starts at Monday 4 Jan 2027, 09:00 IST.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000094"})
@AutoConfigureMockMvc
class PanIndiaApiTest {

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

    @Autowired
    AddressRepository addresses;

    private static final String HOME = """
            {"label":"HOME","house":"Flat 2","street":"Test Road","area":"Andheri West","landmark":"Near the park",
             "pincode":"400053","lat":19.1364,"lng":72.8296}""";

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

    private static String adminToken;

    private String admin() throws Exception {
        if (adminToken == null) {
            adminToken = signIn("ADMIN", "9000000094");
        }
        return adminToken;
    }

    // ---- Cities ----------------------------------------------------------------------------------------------

    @Test
    void theCityListIsPublicWithServedCitiesFirst() throws Exception {
        send(get("/api/v1/cities"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(30)))
                .andExpect(jsonPath("$[0].id").value("bengaluru"))
                .andExpect(jsonPath("$[0].name").value("Bengaluru"))
                .andExpect(jsonPath("$[0].state").value("Karnataka"))
                .andExpect(jsonPath("$[0].served").value(true))
                .andExpect(jsonPath("$[0].professionals").value(9))
                .andExpect(jsonPath("$[1].id").value("mumbai"))
                .andExpect(jsonPath("$[1].professionals").value(3))
                .andExpect(jsonPath("$[7].id").value("ahmedabad"))
                .andExpect(jsonPath("$[7].served").value(true))
                .andExpect(jsonPath("$[8].id").value("gurugram"))
                .andExpect(jsonPath("$[8].served").value(false))
                .andExpect(jsonPath("$[8].professionals").value(0))
                .andExpect(jsonPath("$[29].id").value("nashik"));
    }

    @Test
    void aPlaceIsMatchedByAliasPincodeOrNearestCentre() throws Exception {
        send(get("/api/v1/cities/match").param("name", "Bangalore"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("bengaluru"))
                .andExpect(jsonPath("$.served").value(true))
                .andExpect(jsonPath("$.professionals").value(9));
        send(get("/api/v1/cities/match").param("name", "navi-mumbai"), null, null)
                .andExpect(jsonPath("$.id").value("mumbai"));
        send(get("/api/v1/cities/match").param("name", " GURGAON "), null, null)
                .andExpect(jsonPath("$.id").value("gurugram"))
                .andExpect(jsonPath("$.served").value(false));
        send(get("/api/v1/cities/match").param("pincode", "411001"), null, null)
                .andExpect(jsonPath("$.id").value("pune"))
                .andExpect(jsonPath("$.name").value("Pune"));
        // A name not in the list falls back to the pincode, then the location.
        send(get("/api/v1/cities/match").param("name", "Whitefield").param("pincode", "560066"), null, null)
                .andExpect(jsonPath("$.id").value("bengaluru"));
        send(get("/api/v1/cities/match").param("lat", "12.9698").param("lng", "77.7500"), null, null)
                .andExpect(jsonPath("$.id").value("bengaluru"));
        send(get("/api/v1/cities/match").param("name", "Jaipur"), null, null)
                .andExpect(jsonPath("$.served").value(false))
                .andExpect(jsonPath("$.professionals").value(0));

        send(get("/api/v1/cities/match").param("name", "Shimla").param("pincode", "171001")
                .param("lat", "31.1048").param("lng", "77.1734"), null, null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("CITY_UNKNOWN"));
        send(get("/api/v1/cities/match"), null, null).andExpect(status().isBadRequest());
        send(get("/api/v1/cities/match").param("lat", "12.9"), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(startsWith("lat:")));
    }

    @Test
    void theWaitlistCountsEachPersonOnceAndTheDashboardListsTheMostAskedCityFirst() throws Exception {
        String first = body(send(post("/api/v1/waitlist"), null,
                "{\"city\":\"Jaipur\",\"pincode\":\"302001\",\"mobile\":\"9811100011\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.city").value("Jaipur"))
                .andExpect(jsonPath("$.cityId").value("jaipur"))
                .andExpect(jsonPath("$.pincode").value("302001"))
                .andExpect(jsonPath("$.mobile").value("9811100011")));
        String id = JsonPath.read(first, "$.id");
        send(post("/api/v1/waitlist"), null, "{\"city\":\"jaipur \",\"mobile\":\"+91 98111 00011\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id));
        send(post("/api/v1/waitlist"), null, "{\"city\":\"Jaipur\",\"mobile\":\"9811100012\"}")
                .andExpect(status().isCreated());
        send(post("/api/v1/waitlist"), null, "{\"city\":\"JAIPUR\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.mobile").value(nullValue()));
        send(post("/api/v1/waitlist"), null, "{\"city\":\"Shimla\",\"pincode\":\"171001\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.cityId").value(nullValue()));
        send(post("/api/v1/waitlist"), null, "{\"city\":\"shimla\"}").andExpect(status().isCreated());
        send(post("/api/v1/waitlist"), null, "{\"city\":\"Lucknow\"}").andExpect(status().isCreated());

        send(post("/api/v1/waitlist"), null, "{\"city\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(startsWith("city:")));
        send(post("/api/v1/waitlist"), null, "{\"city\":\"Jaipur\",\"pincode\":\"30200\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(startsWith("pincode:")));
        send(post("/api/v1/waitlist"), null, "{\"city\":\"Jaipur\",\"mobile\":\"12345\"}")
                .andExpect(status().isBadRequest());

        send(get("/api/v1/admin/dashboard"), admin(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.waitlist", hasSize(3)))
                .andExpect(jsonPath("$.waitlist[0].cityId").value("jaipur"))
                .andExpect(jsonPath("$.waitlist[0].city").value("Jaipur"))
                .andExpect(jsonPath("$.waitlist[0].count").value(3))
                .andExpect(jsonPath("$.waitlist[1].cityId").value(nullValue()))
                .andExpect(jsonPath("$.waitlist[1].city").value("Shimla"))
                .andExpect(jsonPath("$.waitlist[1].count").value(2))
                .andExpect(jsonPath("$.waitlist[2].city").value("Lucknow"))
                .andExpect(jsonPath("$.waitlist[2].count").value(1));
        send(get("/api/v1/admin/audit").param("targetId", id), admin(), null)
                .andExpect(jsonPath("$[0].action").value("WAITLIST_JOINED"))
                .andExpect(jsonPath("$[0].detail.city").value("jaipur"));
    }

    // ---- Search ----------------------------------------------------------------------------------------------

    @Test
    void professionalsCarryTheirCity() throws Exception {
        send(get("/api/v1/maids/pro-asha"), null, null)
                .andExpect(jsonPath("$.city").value("bengaluru"))
                .andExpect(jsonPath("$.cityName").value("Bengaluru"))
                .andExpect(jsonPath("$.locality").value("Indiranagar"));
        send(get("/api/v1/maids/pro-hetal-ahmedabad"), null, null)
                .andExpect(jsonPath("$.name").value("Hetal Patel"))
                .andExpect(jsonPath("$.city").value("ahmedabad"))
                .andExpect(jsonPath("$.cityName").value("Ahmedabad"))
                .andExpect(jsonPath("$.locality").value("Satellite"))
                .andExpect(jsonPath("$.mobile").value(nullValue()));
        send(get("/api/v1/maids"), null, null).andExpect(jsonPath("$", hasSize(30)));
    }

    @Test
    void aCitySearchFindsEveryoneInTheCityWithTheAreaAskedForFirst() throws Exception {
        // Tuesday: in Mumbai, Sanjana (Andheri West, from 07:00), Rohan (Powai, from 08:00) and Shabana (Bandra
        // West, from 09:00) clean.
        send(get("/api/v1/maids/search/day").param("city", "mumbai").param("service", "CLEANING")
                .param("date", "2027-01-05"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].maid.id").value("pro-sanjana-mumbai"))
                .andExpect(jsonPath("$[1].maid.id").value("pro-rohan-mumbai"))
                .andExpect(jsonPath("$[2].maid.id").value("pro-shabana-mumbai"))
                .andExpect(jsonPath("$[*].maid.city", everyItem(is("mumbai"))));
        send(get("/api/v1/maids/search/day").param("city", "mumbai").param("locality", "powai")
                .param("service", "CLEANING").param("date", "2027-01-05"), null, null)
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].maid.id").value("pro-rohan-mumbai"))
                .andExpect(jsonPath("$[1].maid.id").value("pro-sanjana-mumbai"));
        // An area from another city only ranks; it doesn't widen or narrow the city.
        send(get("/api/v1/maids/search/day").param("city", "Bombay").param("locality", "Indiranagar")
                .param("service", "CLEANING").param("date", "2027-01-05"), null, null)
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].maid.id").value("pro-sanjana-mumbai"));

        // Wednesday 10:00-11:00 in Delhi: Harpreet (4.9) before Sunil (4.3), unless Dwarka is asked for.
        send(get("/api/v1/maids/search").param("city", "delhi").param("service", "CLEANING")
                .param("start", "2027-01-06T10:00:00+05:30").param("end", "2027-01-06T11:00:00+05:30"), null, null)
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].maid.id").value("pro-harpreet-delhi"))
                .andExpect(jsonPath("$[1].maid.id").value("pro-sunil-delhi"));
        send(get("/api/v1/maids/search").param("city", "delhi").param("locality", "Dwarka")
                .param("service", "CLEANING")
                .param("start", "2027-01-06T10:00:00+05:30").param("end", "2027-01-06T11:00:00+05:30"), null, null)
                .andExpect(jsonPath("$[0].maid.id").value("pro-sunil-delhi"))
                .andExpect(jsonPath("$[0].maid.cityName").value("Delhi"));

        send(get("/api/v1/maids/search/day").param("city", "jaipur").param("service", "CLEANING")
                .param("date", "2027-01-05"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
        send(get("/api/v1/maids/search/day").param("city", "atlantis").param("service", "CLEANING")
                .param("date", "2027-01-05"), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(startsWith("city:")));
    }

    @Test
    void withoutACityTheAreaStillFiltersExactly() throws Exception {
        send(get("/api/v1/maids/search/day").param("locality", "Powai").param("service", "CLEANING")
                .param("date", "2027-01-05"), null, null)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].maid.id").value("pro-rohan-mumbai"));
        send(get("/api/v1/maids/search/day").param("locality", "Indiranagar").param("service", "CLEANING")
                .param("date", "2027-01-05"), null, null)
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].maid.city", everyItem(is("bengaluru"))));
        send(get("/api/v1/maids/search/day").param("service", "CLEANING").param("date", "2027-01-05"), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("locality is required"));
        send(get("/api/v1/maids/search").param("service", "CLEANING")
                .param("start", "2027-01-06T10:00:00+05:30").param("end", "2027-01-06T11:00:00+05:30"), null, null)
                .andExpect(status().isBadRequest());
    }

    // ---- Saved addresses -------------------------------------------------------------------------------------

    @Test
    void aCustomerSavesChangesAndRemovesAddressesThatNobodyElseSees() throws Exception {
        String customer = signIn("CUSTOMER", "9811100001");
        send(get("/api/v1/me/addresses"), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        String home = body(send(post("/api/v1/me/addresses"), customer, HOME)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.label").value("HOME"))
                .andExpect(jsonPath("$.house").value("Flat 2"))
                .andExpect(jsonPath("$.street").value("Test Road"))
                .andExpect(jsonPath("$.area").value("Andheri West"))
                .andExpect(jsonPath("$.landmark").value("Near the park"))
                .andExpect(jsonPath("$.city").value("mumbai"))
                .andExpect(jsonPath("$.pincode").value("400053"))
                .andExpect(jsonPath("$.lat").value(19.1364))
                .andExpect(jsonPath("$.lng").value(72.8296)));
        String homeId = JsonPath.read(home, "$.id");
        String work = body(send(post("/api/v1/me/addresses"), customer,
                "{\"label\":\"WORK\",\"house\":\"Floor 3, Demo Towers\",\"area\":\"Indiranagar\","
                        + "\"city\":\"bengaluru\",\"pincode\":\"560 038\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.city").value("bengaluru"))
                .andExpect(jsonPath("$.pincode").value("560038"))
                .andExpect(jsonPath("$.street").value(nullValue()))
                .andExpect(jsonPath("$.lat").value(nullValue())));
        String workId = JsonPath.read(work, "$.id");
        // Outside the city list: saved without a city.
        send(post("/api/v1/me/addresses"), customer,
                "{\"house\":\"House 7\",\"area\":\"Mall Road\",\"pincode\":\"171001\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.label").value("OTHER"))
                .andExpect(jsonPath("$.city").value(nullValue()));

        send(put("/api/v1/me/addresses/" + homeId), customer, """
                {"label":"OTHER","house":"Flat 2","area":"Powai","pincode":"400076","city":"mumbai"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(homeId))
                .andExpect(jsonPath("$.label").value("OTHER"))
                .andExpect(jsonPath("$.area").value("Powai"))
                .andExpect(jsonPath("$.landmark").value(nullValue()));
        send(get("/api/v1/me/addresses"), customer, null)
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(homeId))
                .andExpect(jsonPath("$[1].id").value(workId));

        String other = signIn("CUSTOMER", "9811100002");
        send(get("/api/v1/me/addresses"), other, null).andExpect(jsonPath("$", hasSize(0)));
        send(put("/api/v1/me/addresses/" + homeId), other, HOME).andExpect(status().isNotFound());
        send(delete("/api/v1/me/addresses/" + homeId), other, null).andExpect(status().isNotFound());
        send(get("/api/v1/me/addresses"), null, null).andExpect(status().isUnauthorized());
        send(get("/api/v1/me/addresses"), signIn("PARTNER", "9000000201"), null)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WRONG_ROLE"));

        send(delete("/api/v1/me/addresses/" + workId), customer, null).andExpect(status().isNoContent());
        send(delete("/api/v1/me/addresses/" + workId), customer, null).andExpect(status().isNotFound());
        send(get("/api/v1/me/addresses"), customer, null)
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[*].id", hasItem(homeId)));

        String accountId = JsonPath.read(body(send(get("/api/v1/me"), customer, null)), "$.id");
        send(get("/api/v1/admin/audit").param("targetId", accountId), admin(), null)
                .andExpect(jsonPath("$[0].action").value("ADDRESS_REMOVED"))
                .andExpect(jsonPath("$[0].detail.addressId").value(workId))
                .andExpect(jsonPath("$[*].action", hasItem("ADDRESS_CHANGED")))
                .andExpect(jsonPath("$[*].action", hasItem("ADDRESS_ADDED")));
    }

    @Test
    void addressesAreCheckedAndLimitedToTen() throws Exception {
        String customer = signIn("CUSTOMER", "9811100003");
        // Each wrong field comes back in errors{field: message}; the detail is that message, ready to show.
        String[][] wrong = {
                {"{\"area\":\"Powai\",\"pincode\":\"400076\"}", "house"},
                {"{\"house\":\"Flat 2\",\"pincode\":\"400076\"}", "area"},
                {"{\"house\":\"Flat 2\",\"area\":\"Powai\"}", "pincode"},
                {"{\"house\":\"Flat 2\",\"area\":\"Powai\",\"pincode\":\"040076\"}", "pincode"},
                {"{\"house\":\"Flat 2\",\"area\":\"Powai\",\"pincode\":\"40007\"}", "pincode"},
                {"{\"house\":\"Flat 2\",\"area\":\"Powai\",\"pincode\":\"400076\",\"city\":\"atlantis\"}", "city"},
                {"{\"house\":\"Flat 2\",\"area\":\"Powai\",\"pincode\":\"400076\",\"label\":\"HOSTEL\"}", "label"},
                {"{\"house\":\"Flat 2\",\"area\":\"Powai\",\"pincode\":\"400076\",\"lat\":19.1}", "lat"}};
        for (String[] each : wrong) {
            String detail = JsonPath.read(body(send(post("/api/v1/me/addresses"), customer, each[0])
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors." + each[1]).isString())), "$.detail");
            send(post("/api/v1/me/addresses"), customer, each[0])
                    .andExpect(jsonPath("$.errors." + each[1]).value(detail));
        }
        // Every wrong field at once.
        send(post("/api/v1/me/addresses"), customer, "{\"pincode\":\"12\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.house").value("Enter the flat or house number, up to 80 characters"))
                .andExpect(jsonPath("$.errors.area").value("Enter the area, 2 to 80 characters"))
                .andExpect(jsonPath("$.errors.pincode").value("Enter the 6-digit pincode"))
                .andExpect(jsonPath("$.detail").value("Enter the flat or house number, up to 80 characters"));
        for (int i = 1; i <= 10; i++) {
            send(post("/api/v1/me/addresses"), customer,
                    "{\"house\":\"Flat %d\",\"area\":\"Powai\",\"pincode\":\"400076\"}".formatted(i))
                    .andExpect(status().isCreated());
        }
        send(post("/api/v1/me/addresses"), customer, HOME)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ADDRESS_LIMIT"));
        send(get("/api/v1/me/addresses"), customer, null).andExpect(jsonPath("$", hasSize(10)));
    }

    @Test
    void deletingTheAccountRemovesItsAddresses() throws Exception {
        String customer = signIn("CUSTOMER", "9811100004");
        send(post("/api/v1/me/addresses"), customer, HOME).andExpect(status().isCreated());
        String accountId = JsonPath.read(body(send(get("/api/v1/me"), customer, null)), "$.id");
        assertThat(addresses.findByAccountId(accountId)).hasSize(1);
        send(get("/api/v1/me/deletion"), customer, null)
                .andExpect(jsonPath("$.removed", hasItem("Your saved addresses")));

        send(delete("/api/v1/me"), customer, "{\"confirm\":\"DELETE\"}").andExpect(status().isOk());
        assertThat(addresses.findByAccountId(accountId)).isEmpty();
    }

    // ---- Professionals in any city ---------------------------------------------------------------------------

    @Test
    void aProfessionalJoinsInAnotherCityAndAdminsFilterAndMoveProfessionalsByCity() throws Exception {
        String partner = signIn("PARTNER", "9000000151");
        String application = """
                {"name":"Demo Partner","gender":"FEMALE","city":%s,"locality":"%s","experienceYears":3,
                 "languages":["Marathi"],"bio":"Careful and quick.",
                 "days":["MONDAY","TUESDAY"],"from":"08:00","to":"14:00","services":{"CLEANING":399}}""";
        send(post("/api/v1/partners/applications"), partner, application.formatted("\"atlantis\"", "Aundh"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(startsWith("city:")));
        String applied = body(send(post("/api/v1/partners/applications"), partner,
                application.formatted("\"pune\"", "baner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("APPLIED"))
                .andExpect(jsonPath("$.professional.city").value("pune"))
                .andExpect(jsonPath("$.professional.cityName").value("Pune"))
                .andExpect(jsonPath("$.professional.locality").value("Baner"))); // Amol's spelling
        String maidId = JsonPath.read(applied, "$.professional.id");

        // Without a city: Bengaluru, any area.
        String other = signIn("PARTNER", "9000000152");
        send(post("/api/v1/partners/applications"), other, application.formatted("null", "Whitefield"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.professional.city").value("bengaluru"))
                .andExpect(jsonPath("$.professional.locality").value("Whitefield"));

        String admin = admin();
        send(get("/api/v1/admin/partners").param("city", "pune"), admin, null)
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].maidId").value(maidId)) // applicants first
                .andExpect(jsonPath("$[*].city", everyItem(is("pune"))))
                .andExpect(jsonPath("$[0].cityName").value("Pune"));
        send(get("/api/v1/admin/partners").param("city", "mumbai").param("status", "APPROVED"), admin, null)
                .andExpect(jsonPath("$", hasSize(3)));
        send(get("/api/v1/admin/partners").param("city", "atlantis"), admin, null)
                .andExpect(status().isBadRequest());

        send(patch("/api/v1/admin/partners/pro-deepa"), admin, "{\"city\":\"pune\",\"locality\":\"Kothrud\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profile.city").value("pune"))
                .andExpect(jsonPath("$.profile.locality").value("Kothrud"))
                .andExpect(jsonPath("$.summary.city").value("pune"));
        send(patch("/api/v1/admin/partners/pro-deepa"), admin, "{\"city\":\"atlantis\"}")
                .andExpect(status().isBadRequest());
        send(patch("/api/v1/admin/partners/pro-deepa"), admin, "{\"locality\":\"K\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(startsWith("locality:")));
        send(get("/api/v1/admin/partners/pro-deepa"), admin, null)
                .andExpect(jsonPath("$.profile.locality").value("Kothrud"))
                .andExpect(jsonPath("$.profile.name").value("Deepa Kulkarni"));
    }
}
