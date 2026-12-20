package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
 * The server-driven customer app (docs/SERVER_DRIVEN_API.md in the apps' repository): bootstrap, catalogue, home,
 * places, the cart's bill, times and booking, and the media the app shows. Sign-in is enforced, so the public and
 * optional-sign-in routes are shown to work without a token. The clock starts at Monday 4 Jan 2027, 09:00 IST.
 * Each booking test works in its own city so they don't take each other's professionals.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000093"})
@AutoConfigureMockMvc
class ServerDrivenApiTest {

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

    private String address(String token, String json) throws Exception {
        return JsonPath.read(body(send(post("/api/v1/me/addresses"), token, json)
                .andExpect(status().isCreated())), "$.id");
    }

    // ---- Bootstrap, catalogue, media -------------------------------------------------------------------------

    @Test
    void bootstrapIsPublicAndCarriesTheWordsAndSettings() throws Exception {
        String version = JsonPath.read(body(send(get("/api/v1/app/bootstrap").param("app", "customer"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").isString())
                .andExpect(jsonPath("$.copy").isMap())
                .andExpect(jsonPath("$.config.map.tileUrl").value("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
                .andExpect(jsonPath("$.config.map.attribution").value("© OpenStreetMap contributors"))
                .andExpect(jsonPath("$.config.map.userAgent").value("MaidOnDemandDemo/1.0 (demo app)"))
                .andExpect(jsonPath("$.config.map.minZoom").value(5))
                .andExpect(jsonPath("$.config.map.maxZoom").value(19))
                .andExpect(jsonPath("$.config.map.defaultZoom").value(17))
                .andExpect(jsonPath("$.config.map.fallback.lat").value(12.9716))
                .andExpect(jsonPath("$.config.map.fallback.lng").value(77.5946))
                .andExpect(jsonPath("$.config.cart.maxItems").value(8))
                .andExpect(jsonPath("$.config.cart.maxMinutes").value(240))), "$.version");
        // Same content, same version; a stale token doesn't get in the way.
        send(get("/api/v1/app/bootstrap"), "not-a-token", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(version));
        send(get("/api/v1/app/bootstrap").param("app", "nobody"), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.app").isString());
    }

    @Test
    void theCatalogueIsPublicAndPricedForTheCity() throws Exception {
        send(get("/api/v1/catalogue").param("city", "Bangalore"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.city").value("bengaluru"))
                .andExpect(jsonPath("$.categories[*].id", hasItem("care")))
                .andExpect(jsonPath("$.services", hasSize(greaterThanOrEqualTo(16))))
                .andExpect(jsonPath("$.services[0].id").value("sweeping-mopping"))
                .andExpect(jsonPath("$.services[0].name").value("Sweeping & Mopping"))
                .andExpect(jsonPath("$.services[0].category").value("cleaning"))
                .andExpect(jsonPath("$.services[0].image").value("/media/task_mopping.jpg"))
                .andExpect(jsonPath("$.services[0].badge").value(nullValue()))
                .andExpect(jsonPath("$.services[0].ratingLabel").value("4.8 (2.1k)"))
                .andExpect(jsonPath("$.services[0].fromPriceLabel").value("₹47"))
                .andExpect(jsonPath("$.services[0].fromMrpLabel").value("₹125"))
                .andExpect(jsonPath("$.services[0].defaultMinutes").value(30))
                .andExpect(jsonPath("$.services[0].durations", hasSize(3)))
                .andExpect(jsonPath("$.services[0].durations[1].minutes").value(60))
                .andExpect(jsonPath("$.services[0].durations[1].label").value("60 mins"))
                .andExpect(jsonPath("$.services[0].durations[1].priceLabel").value("₹79"))
                .andExpect(jsonPath("$.services[0].durations[1].mrpLabel").value("₹250"))
                .andExpect(jsonPath("$.services[0].summary").isString())
                .andExpect(jsonPath("$.services[0].included").isArray())
                .andExpect(jsonPath("$.services[0].excluded").isArray())
                .andExpect(jsonPath("$.services[0].steps", hasSize(3)))
                .andExpect(jsonPath("$.services[0].steps[0].title").isString())
                .andExpect(jsonPath("$.services[0].faqs[0].question").isString())
                .andExpect(jsonPath("$.services[0].pairsWith", hasSize(3)))
                // The skill it needs, for "See all professionals" (who offers it).
                .andExpect(jsonPath("$.services[0].skill").value("CLEANING"))
                .andExpect(jsonPath("$.services[*].id", hasItem("elder-care-help")));
        // Outside the metros prices are lower.
        send(get("/api/v1/catalogue").param("city", "jaipur"), null, null)
                .andExpect(jsonPath("$.services[0].fromPriceLabel").value("₹42"))
                .andExpect(jsonPath("$.services[0].fromMrpLabel").value("₹113"));
        send(get("/api/v1/catalogue").param("city", "atlantis"), null, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.city").value("Pick a city from the list"));
    }

    @Test
    void mediaIsServedWithoutSignInAndCachedForADay() throws Exception {
        send(get("/media/task_mopping.jpg"), null, null)
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("Cache-Control", containsString("max-age=86400")));
        send(get("/media/no-such-photo.jpg"), null, null).andExpect(status().isNotFound());
    }

    @Test
    void everyPictureTheCatalogueNamesIsServed() throws Exception {
        String catalogue = body(send(get("/api/v1/catalogue"), null, null));
        List<String> images = JsonPath.read(catalogue, "$.services[*].image");
        List<String> ids = JsonPath.read(catalogue, "$.services[*].id");
        List<List<String>> pairs = JsonPath.read(catalogue, "$.services[*].pairsWith");
        for (String image : images) {
            send(get(image), null, null).andExpect(status().isOk());
        }
        pairs.forEach(list -> assertThat(ids).containsAll(list));
    }

    // ---- Home -------------------------------------------------------------------------------------------------

    @Test
    void homeWorksSignedOutFromTheCity() throws Exception {
        send(get("/api/v1/app/home").param("city", "bengaluru"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header.title").value("Bengaluru"))
                .andExpect(jsonPath("$.header.subtitle").isString())
                .andExpect(jsonPath("$.wallet.badge").value(nullValue()))
                .andExpect(jsonPath("$.gift.badge").value("₹100"))
                .andExpect(jsonPath("$.hero.title").value("One professional, multiple home services"))
                .andExpect(jsonPath("$.hero.image").doesNotExist())
                .andExpect(jsonPath("$.instant.available").value(true))
                .andExpect(jsonPath("$.instant.title").value("Get Instant Service"))
                .andExpect(jsonPath("$.instant.caption").value("At your door in about 30 min"))
                .andExpect(jsonPath("$.schedule.title").value("Schedule for later"))
                .andExpect(jsonPath("$.schedule.action").value("Pick a slot"))
                .andExpect(jsonPath("$.sections", hasSize(2)))
                .andExpect(jsonPath("$.sections[0].title").value("Popular"))
                .andExpect(jsonPath("$.sections[1].title").value("All house help services"))
                .andExpect(jsonPath("$.sections[1].subtitle").value("Add tasks, then book now or for later"))
                .andExpect(jsonPath("$.sections[1].serviceIds", hasSize(19)))
                .andExpect(jsonPath("$.signOff.wordmark").value("Maid on Demand"))
                .andExpect(jsonPath("$.trust").doesNotExist())
                .andExpect(jsonPath("$.notice").value(nullValue()));
    }

    @Test
    void homeSignedInShowsTheAddressAndTheBalance() throws Exception {
        String customer = signIn("CUSTOMER", "9822200001");
        String home = address(customer, """
                {"label":"HOME","house":"Flat 2","street":"Test Road","area":"Andheri West","pincode":"400053"}""");
        String other = address(customer, """
                {"label":"OTHER","name":"Mum's place","house":"House 7","area":"Powai","pincode":"400076"}""");
        send(get("/api/v1/me/addresses"), customer, null)
                .andExpect(jsonPath("$[0].title").value("Home"))
                .andExpect(jsonPath("$[0].subtitle").value("Flat 2, Test Road, Andheri West, Mumbai"))
                .andExpect(jsonPath("$[1].title").value("Mum's place"))
                .andExpect(jsonPath("$[1].name").value("Mum's place"))
                .andExpect(jsonPath("$[1].subtitle").value("House 7, Powai, Mumbai"));

        // The address's city (Mumbai, served) wins over the city asked for (Jaipur, not served yet).
        send(get("/api/v1/app/home").param("city", "jaipur").param("addressId", home), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header.title").value("Home"))
                .andExpect(jsonPath("$.header.subtitle").value("Flat 2, Test Road, Andheri West, Mumbai"))
                .andExpect(jsonPath("$.sections", hasSize(2)))
                .andExpect(jsonPath("$.notice").value(nullValue()))
                .andExpect(jsonPath("$.wallet.badge").value(nullValue()));

        send(post("/api/v1/wallet/top-ups").header("Idempotency-Key", "home-top-1"), customer, """
                {"amount":500,"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""")
                .andExpect(status().isCreated());
        send(get("/api/v1/app/home").param("addressId", other), customer, null)
                .andExpect(jsonPath("$.header.title").value("Mum's place"))
                .andExpect(jsonPath("$.wallet.badge").value("₹525"));

        // Someone else's address is not found.
        String stranger = signIn("CUSTOMER", "9822200002");
        send(get("/api/v1/app/home").param("addressId", home), stranger, null).andExpect(status().isNotFound());
        // An expired or unknown token is ignored on optional sign-in: the home screen still loads.
        send(get("/api/v1/app/home").param("city", "mumbai"), "stale-token", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header.title").value("Mumbai"));
    }

    @Test
    void homeInACityWeDontServeYetSaysSo() throws Exception {
        send(get("/api/v1/app/home").param("city", "jaipur"), null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.header.title").value("Jaipur"))
                .andExpect(jsonPath("$.sections", hasSize(0)))
                .andExpect(jsonPath("$.instant.available").value(false))
                .andExpect(jsonPath("$.notice.title").value("We're not in Jaipur yet"))
                .andExpect(jsonPath("$.notice.body").isString())
                .andExpect(jsonPath("$.notice.action").value("Notify me"))
                .andExpect(jsonPath("$.signOff.wordmark").value("Maid on Demand"));
    }

    @Test
    void instantIsClosedOutsideServiceHours() throws Exception {
        Instant before = clock.instant();
        try {
            clock.set(Fixtures.ist("2027-01-04T22:00"));
            send(get("/api/v1/app/home").param("city", "pune"), null, null)
                    .andExpect(jsonPath("$.instant.available").value(false))
                    .andExpect(jsonPath("$.instant.caption").value("Back at 7 am tomorrow"));
            clock.set(Fixtures.ist("2027-01-05T06:00"));
            send(get("/api/v1/app/home").param("city", "pune"), null, null)
                    .andExpect(jsonPath("$.instant.available").value(false))
                    .andExpect(jsonPath("$.instant.caption").value("Back at 7 am"));
            send(post("/api/v1/cart/slots"), null, """
                    {"city":"pune","items":[{"serviceId":"utensils","minutes":30}]}""")
                    .andExpect(jsonPath("$.instant.available").value(false))
                    .andExpect(jsonPath("$.notice").value(startsWith("Instant service runs from 7 am to 9 pm")))
                    .andExpect(jsonPath("$.days[0].label").value("Today"))
                    .andExpect(jsonPath("$.days[0].periods[0].slots[0].label").value("7:00 am"));
        } finally {
            clock.set(before);
        }
    }

    // ---- Places -----------------------------------------------------------------------------------------------

    @Test
    void placesResolveToOurCities() throws Exception {
        send(post("/api/v1/places/resolve"), null, """
                {"lat":13.01,"lng":80.25,"street":"7 Lake View Road","area":"Adyar","city":"Chennai",
                 "pincode":"600020"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.area").value("Adyar"))
                .andExpect(jsonPath("$.street").value("7 Lake View Road"))
                .andExpect(jsonPath("$.cityId").value("chennai"))
                .andExpect(jsonPath("$.cityName").value("Chennai"))
                .andExpect(jsonPath("$.pincode").value("600020"))
                .andExpect(jsonPath("$.lat").value(13.01))
                .andExpect(jsonPath("$.lng").value(80.25))
                .andExpect(jsonPath("$.served").value(true))
                .andExpect(jsonPath("$.title").value("Adyar"))
                .andExpect(jsonPath("$.subtitle").value("7 Lake View Road, Adyar, Chennai 600020"))
                .andExpect(jsonPath("$.notice").value(nullValue()));
        // By the pin alone (nearest centre), when the geocoder found no city name.
        send(post("/api/v1/places/resolve"), null, "{\"lat\":19.12,\"lng\":72.85,\"area\":\"Andheri\"}")
                .andExpect(jsonPath("$.cityId").value("mumbai"))
                .andExpect(jsonPath("$.subtitle").value("Andheri, Mumbai"));
        // In the list but not served yet.
        send(post("/api/v1/places/resolve"), null, "{\"city\":\"Jaipur\",\"area\":\"C Scheme\",\"pincode\":\"302001\"}")
                .andExpect(jsonPath("$.cityId").value("jaipur"))
                .andExpect(jsonPath("$.served").value(false))
                .andExpect(jsonPath("$.notice").value(startsWith("We're not in Jaipur yet")));
    }

    @Test
    void aPlaceOutsideOurListSaysSo() throws Exception {
        send(post("/api/v1/places/resolve"), null, """
                {"lat":32.24,"lng":77.19,"area":"Old Manali","city":"Manali","pincode":"175131"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cityId").value(nullValue()))
                .andExpect(jsonPath("$.cityName").value("Manali"))
                .andExpect(jsonPath("$.served").value(false))
                .andExpect(jsonPath("$.title").value("Old Manali"))
                .andExpect(jsonPath("$.notice").value("We don't serve Manali yet. We'll tell you when we arrive."));
        send(post("/api/v1/places/resolve"), null, "{\"lat\":12.9}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.lat").value("Send lat and lng together"));
        send(post("/api/v1/places/resolve"), null, "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.lat").isString());
    }

    // ---- Cart: quote and slots --------------------------------------------------------------------------------

    @Test
    void aQuoteAddsUpTheBillOnTheServer() throws Exception {
        send(post("/api/v1/cart/quote"), null, """
                {"city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30}],"mode":"INSTANT",
                 "start":null,"tip":0}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.title").value("1 service"))
                .andExpect(jsonPath("$.summary.subtitle").value("Sweeping & Mopping"))
                .andExpect(jsonPath("$.summary.durationLabel").value("30 mins"))
                .andExpect(jsonPath("$.summary.totalMinutes").value(30))
                .andExpect(jsonPath("$.items[0].serviceId").value("sweeping-mopping"))
                .andExpect(jsonPath("$.items[0].name").value("Sweeping & Mopping"))
                .andExpect(jsonPath("$.items[0].image").value("/media/task_mopping.jpg"))
                .andExpect(jsonPath("$.items[0].minutes").value(30))
                .andExpect(jsonPath("$.items[0].minutesLabel").value("30 mins"))
                .andExpect(jsonPath("$.items[0].priceLabel").value("₹47"))
                .andExpect(jsonPath("$.items[0].mrpLabel").value("₹125"))
                .andExpect(jsonPath("$.items[0].canAdd").value(true))
                .andExpect(jsonPath("$.items[0].canRemove").value(true))
                .andExpect(jsonPath("$.lines", hasSize(3)))
                .andExpect(jsonPath("$.lines[0].label").value("Item total"))
                .andExpect(jsonPath("$.lines[0].value").value("₹47"))
                .andExpect(jsonPath("$.lines[0].strike").value("₹125"))
                .andExpect(jsonPath("$.lines[1].label").value("Professional service fee"))
                .andExpect(jsonPath("$.lines[1].value").value("₹5"))
                .andExpect(jsonPath("$.lines[2].label").value("GST & service fees"))
                .andExpect(jsonPath("$.lines[2].value").value("₹2.60"))
                .andExpect(jsonPath("$.lines[2].info").isString())
                .andExpect(jsonPath("$.total.label").value("To pay"))
                .andExpect(jsonPath("$.total.value").value("₹54.60"))
                .andExpect(jsonPath("$.total.paise").value(5460))
                .andExpect(jsonPath("$.savings").value("₹78 saved on the total!"))
                .andExpect(jsonPath("$.tips.title").value("Say thanks with a tip"))
                .andExpect(jsonPath("$.tips.options[0].label").value("₹20"))
                .andExpect(jsonPath("$.tips.options[1].amount").value(30))
                .andExpect(jsonPath("$.tips.options[1].tag").value("Popular"))
                .andExpect(jsonPath("$.about.title").value("About your service"))
                .andExpect(jsonPath("$.about.caption").value("3 inclusions, 4 exclusions"))
                .andExpect(jsonPath("$.problem").value(nullValue()));

        // A Saturday-morning slot carries the busy-time surcharge; the tip is added last.
        send(post("/api/v1/cart/quote"), null, """
                {"city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":60},
                 {"serviceId":"utensils","minutes":30}],"mode":"SCHEDULED","start":"2027-01-09T08:00:00+05:30",
                 "tip":30}""")
                .andExpect(jsonPath("$.summary.title").value("2 services"))
                .andExpect(jsonPath("$.summary.subtitle").value("Sweeping & Mopping, Utensils"))
                .andExpect(jsonPath("$.summary.durationLabel").value("90 mins"))
                .andExpect(jsonPath("$.lines[*].label", is(List.of("Item total", "Professional service fee",
                        "Weekend morning", "GST & service fees", "Tip"))))
                .andExpect(jsonPath("$.lines[0].value").value("₹126"))
                .andExpect(jsonPath("$.lines[0].strike").value("₹369"))
                .andExpect(jsonPath("$.lines[2].value").value("₹20"))
                .andExpect(jsonPath("$.lines[3].value").value("₹7.55"))
                .andExpect(jsonPath("$.lines[4].value").value("₹30"))
                .andExpect(jsonPath("$.total.value").value("₹188.55"))
                .andExpect(jsonPath("$.total.paise").value(18855))
                .andExpect(jsonPath("$.savings").value("₹243 saved on the total!"))
                .andExpect(jsonPath("$.about.caption").value("6 inclusions, 8 exclusions"));
    }

    @Test
    void aBadCartIsRefusedLineByLine() throws Exception {
        send(post("/api/v1/cart/quote"), null, """
                {"city":"bengaluru","items":[{"serviceId":"teleport","minutes":30},
                 {"serviceId":"sweeping-mopping","minutes":45},{"serviceId":"utensils","minutes":30},
                 {"serviceId":"utensils","minutes":60}]}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['items[0].serviceId']").isString())
                .andExpect(jsonPath("$.errors['items[1].minutes']")
                        .value("Sweeping & Mopping can be booked for 30, 60, 90 mins"))
                .andExpect(jsonPath("$.errors['items[3].serviceId']").value("Utensils is already in the cart"))
                .andExpect(jsonPath("$.errors['items[2].serviceId']").doesNotExist());
        send(post("/api/v1/cart/quote"), null, "{\"city\":\"bengaluru\",\"items\":[]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.items").value("Add a service to continue"));
        send(post("/api/v1/cart/quote"), null, """
                {"city":"bengaluru","items":[{"serviceId":"utensils","minutes":30}],"tip":5000}""")
                .andExpect(status().isBadRequest());
    }

    @Test
    void aCartThatCantBeBookedAsItIsSaysWhy() throws Exception {
        send(post("/api/v1/cart/quote"), null, """
                {"city":"bengaluru","items":[{"serviceId":"hourly-help","minutes":240},
                 {"serviceId":"utensils","minutes":30}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problem").value(startsWith("One visit can be up to 240 mins")))
                .andExpect(jsonPath("$.items[*].canAdd", everyItem(is(false))));
        // Nobody in Hyderabad offers babysitting help.
        send(post("/api/v1/cart/quote"), null, """
                {"city":"hyderabad","items":[{"serviceId":"babysitting-help","minutes":30}]}""")
                .andExpect(jsonPath("$.problem")
                        .value("No single professional in Hyderabad does all of these yet. Remove a service to book "
                                + "the rest."));
        send(post("/api/v1/cart/slots"), null, """
                {"city":"hyderabad","items":[{"serviceId":"babysitting-help","minutes":30}]}""")
                .andExpect(jsonPath("$.instant.available").value(false))
                .andExpect(jsonPath("$.days", hasSize(0)))
                .andExpect(jsonPath("$.notice").value(startsWith("No single professional in Hyderabad")));
    }

    @Test
    void slotsAreGroupedByDayAndPartOfTheDay() throws Exception {
        String slots = body(send(post("/api/v1/cart/slots"), null, """
                {"city":"bengaluru","area":"Indiranagar","items":[{"serviceId":"sweeping-mopping","minutes":30}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instant.available").value(true))
                .andExpect(jsonPath("$.instant.title").value("Get Instant Service"))
                .andExpect(jsonPath("$.notice").value(nullValue()))
                .andExpect(jsonPath("$.note").value("Professionals arrive within 30 minutes of the time you choose."))
                .andExpect(jsonPath("$.days", hasSize(7)))
                .andExpect(jsonPath("$.days[0].date").value("2027-01-04"))
                .andExpect(jsonPath("$.days[0].label").value("Today"))
                .andExpect(jsonPath("$.days[0].periods[0].id").value("morning"))
                .andExpect(jsonPath("$.days[0].periods[0].label").value("Morning"))
                // 09:00 now, 30 minutes' notice: the first start on the hourly grid is 10:00.
                .andExpect(jsonPath("$.days[0].periods[0].slots[0].start").value("2027-01-04T04:30:00Z"))
                .andExpect(jsonPath("$.days[0].periods[0].slots[0].label").value("10:00 am"))
                .andExpect(jsonPath("$.days[0].periods[0].slots[0].tag").value(nullValue()))
                .andExpect(jsonPath("$.days[0].periods[1].id").value("afternoon"))
                .andExpect(jsonPath("$.days[0].periods[2].id").value("evening"))
                .andExpect(jsonPath("$.days[1].label").value("Tomorrow"))
                .andExpect(jsonPath("$.days[2].label").value("Wed, 6 Jan")));
        // Saturday morning carries the surcharge on the slot itself.
        List<String> saturdayTags = JsonPath.read(slots, "$.days[5].periods[0].slots[?(@.label == '8:00 am')].tag");
        assertThat(saturdayTags).containsExactly("+₹20");

        // Babysitting and cooking together: only those who do both count. In Bengaluru on a Monday that is
        // Asha (07:00-21:00); Geetha also does both but has Mondays off.
        send(post("/api/v1/cart/slots"), null, """
                {"city":"bengaluru","items":[{"serviceId":"babysitting-help","minutes":60},
                 {"serviceId":"home-cooking","minutes":60}]}""")
                .andExpect(jsonPath("$.days[0].periods[*].slots[*].label", not(hasItem("9:00 pm"))))
                .andExpect(jsonPath("$.days[0].periods[2].slots[-1].label").value("7:00 pm"));
    }

    // ---- Cart: booking ----------------------------------------------------------------------------------------

    @Test
    void aCartIsBookedPaidAndWorkedByOneProfessional() throws Exception {
        String customer = signIn("CUSTOMER", "9822200011");
        String indiranagar = address(customer, """
                {"label":"HOME","house":"Flat 4B","street":"12th Main","area":"Indiranagar","pincode":"560038"}""");
        String cart = """
                {"addressId":"%s","city":"bengaluru","items":[{"serviceId":"sweeping-mopping","minutes":30},
                 {"serviceId":"utensils","minutes":30}],"mode":"INSTANT","start":null,"tip":20}"""
                .formatted(indiranagar);
        Instant now = clock.instant();
        String booking = body(send(post("/api/v1/cart/bookings").header("Idempotency-Key", "cart-1"), customer, cart)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.type").value("INSTANT"))
                .andExpect(jsonPath("$.service").value("CLEANING"))
                // Same area first, then the best rated: Lakshmi (Indiranagar, 4.9).
                .andExpect(jsonPath("$.maidId").value("pro-lakshmi"))
                .andExpect(jsonPath("$.tasks", hasSize(2)))
                .andExpect(jsonPath("$.tasks[0].serviceId").value("sweeping-mopping"))
                .andExpect(jsonPath("$.tasks[0].name").value("Sweeping & Mopping"))
                .andExpect(jsonPath("$.tasks[0].minutes").value(30))
                .andExpect(jsonPath("$.tasks[1].serviceId").value("utensils"))
                // 47 + 47 + 5 fee = 99, GST 4.95, tip 20.
                .andExpect(jsonPath("$.activeTotal").value(123.95))
                .andExpect(jsonPath("$.occurrences[0].tip").value(20.0))
                .andExpect(jsonPath("$.display.title").value("Sweeping & Mopping + 1 more"))
                .andExpect(jsonPath("$.display.subtitle").value("With Lakshmi G for 60 mins"))
                .andExpect(jsonPath("$.display.statusLabel").value("Waiting for payment"))
                .andExpect(jsonPath("$.display.image").value("/media/task_mopping.jpg"))
                // A short reference for support calls, the same in every app: never the raw id.
                .andExpect(jsonPath("$.display.reference").value(matchesPattern("#[0-9A-F]{8}")))
                .andExpect(jsonPath("$.customer.address").value(startsWith("Flat 4B, 12th Main, Indiranagar"))));
        String id = JsonPath.read(booking, "$.id");
        String start = JsonPath.read(booking, "$.occurrences[0].start");
        // Instant: now rounded up to 5 minutes, plus the 30-minute arrival window; the visit is 60 minutes.
        Instant visitStart = Instant.parse(start);
        assertThat(visitStart).isAfterOrEqualTo(now.plus(Duration.ofMinutes(30)))
                .isBefore(now.plus(Duration.ofMinutes(36)));
        assertThat(visitStart.getEpochSecond() % 300).isZero();
        assertThat(Instant.parse(JsonPath.read(booking, "$.occurrences[0].end")))
                .isEqualTo(visitStart.plus(Duration.ofMinutes(60)));
        assertThat(JsonPath.<String>read(booking, "$.display.whenLabel")).startsWith("Today, 9:");

        // The same request again is the same booking.
        send(post("/api/v1/cart/bookings").header("Idempotency-Key", "cart-1"), customer, cart)
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id));

        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", "cart-pay-1"), customer, """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(123.95))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        send(get("/api/v1/bookings/" + id), customer, null)
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.display.statusLabel").value("Booked"));

        String lakshmi = signIn("PARTNER", "9000000002");
        send(get("/api/v1/partners/pro-lakshmi/jobs"), lakshmi, null)
                .andExpect(jsonPath("$[?(@.bookingId == '%s')].tasks[*].serviceId".formatted(id),
                        is(List.of("sweeping-mopping", "utensils"))))
                // The payout is on the cart's price: (123.95 - 20 tip) less 20% commission, plus the tip.
                .andExpect(jsonPath("$[?(@.bookingId == '%s')].payout".formatted(id), is(List.of(103.16))));
        send(post("/api/v1/bookings/" + id + "/acceptance"), lakshmi, null).andExpect(status().isOk());
        send(get("/api/v1/bookings/" + id), customer, null)
                .andExpect(jsonPath("$.display.statusLabel").value("Confirmed"));
        send(get("/api/v1/bookings"), customer, null)
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].tasks", hasSize(2)));
    }

    @Test
    void aScheduledCartBooksTheBestProfessionalForTheWholeVisit() throws Exception {
        String customer = signIn("CUSTOMER", "9822200021");
        String saket = address(customer, """
                {"label":"WORK","house":"B-12","area":"Saket","pincode":"110017"}""");
        String booking = body(send(post("/api/v1/cart/bookings").header("Idempotency-Key", "cart-delhi-1"),
                customer, """
                {"addressId":"%s","city":"delhi","items":[{"serviceId":"home-cooking","minutes":60},
                 {"serviceId":"utensils","minutes":30}],"mode":"SCHEDULED","start":"2027-01-05T10:00:00+05:30",
                 "tip":0}""".formatted(saket))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("SCHEDULED"))
                .andExpect(jsonPath("$.service").value("COOKING"))
                .andExpect(jsonPath("$.maidId").value("pro-harpreet-delhi"))
                .andExpect(jsonPath("$.occurrences[0].start").value("2027-01-05T04:30:00Z"))
                .andExpect(jsonPath("$.occurrences[0].end").value("2027-01-05T06:00:00Z"))
                // 129 + 47 + 5 = 181, GST 9.05.
                .andExpect(jsonPath("$.activeTotal").value(190.05))
                .andExpect(jsonPath("$.display.whenLabel").value("Tomorrow, 10:00 am"))
                .andExpect(jsonPath("$.display.subtitle").value("With Harpreet K for 90 mins")));
        assertThat(JsonPath.<String>read(booking, "$.display.title")).isEqualTo("Home Cooking + 1 more");

        // That time is now taken for Harpreet; Pooja (Lajpat Nagar, also cooks and washes up) is next.
        send(post("/api/v1/cart/bookings").header("Idempotency-Key", "cart-delhi-2"), customer, """
                {"addressId":"%s","city":"delhi","items":[{"serviceId":"utensils","minutes":30},
                 {"serviceId":"home-cooking","minutes":60}],"mode":"SCHEDULED","start":"2027-01-05T10:00:00+05:30"}"""
                .formatted(saket))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.maidId").value("pro-pooja-delhi"))
                .andExpect(jsonPath("$.service").value("DISHWASHING"));
        // Too soon, and outside service hours.
        send(post("/api/v1/cart/bookings"), customer, """
                {"addressId":"%s","items":[{"serviceId":"utensils","minutes":30}],"mode":"SCHEDULED",
                 "start":"2027-01-04T09:10:00+05:30"}""".formatted(saket))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.start").value("Pick a time at least 30 minutes from now"));
        send(post("/api/v1/cart/bookings"), customer, """
                {"addressId":"%s","items":[{"serviceId":"utensils","minutes":30}],"mode":"SCHEDULED",
                 "start":"2027-01-05T20:45:00+05:30"}""".formatted(saket))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.start").value(startsWith("Visits run from 7 am to 9 pm")));
    }

    @Test
    void whenNobodyIsFreeTheBookingIsRefusedWithNoProfessional() throws Exception {
        String customer = signIn("CUSTOMER", "9822200031");
        String powai = address(customer, """
                {"label":"HOME","house":"Flat 9","area":"Powai","pincode":"400076"}""");
        String babysitting = """
                {"addressId":"%s","city":"mumbai","items":[{"serviceId":"babysitting-help","minutes":30}],
                 "mode":"INSTANT"}""".formatted(powai);
        // Only Shabana does babysitting help in Mumbai.
        send(post("/api/v1/cart/bookings").header("Idempotency-Key", "mumbai-1"), customer, babysitting)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.maidId").value("pro-shabana-mumbai"));
        send(post("/api/v1/cart/bookings").header("Idempotency-Key", "mumbai-2"), customer, babysitting)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_PROFESSIONAL"))
                .andExpect(jsonPath("$.detail")
                        .value("All our professionals are busy right now. Please schedule this booking for later."));
        send(post("/api/v1/cart/slots"), customer, """
                {"city":"mumbai","items":[{"serviceId":"babysitting-help","minutes":30}]}""")
                .andExpect(jsonPath("$.instant.available").value(false))
                .andExpect(jsonPath("$.instant.caption").value("Everyone is busy right now"))
                .andExpect(jsonPath("$.notice")
                        .value("All our professionals are busy right now. Please schedule this booking for later."));
        // Nobody in Hyderabad does babysitting at all.
        String hyderabad = address(customer, """
                {"label":"OTHER","house":"Villa 3","area":"Kondapur","pincode":"500084"}""");
        send(post("/api/v1/cart/bookings"), customer, """
                {"addressId":"%s","items":[{"serviceId":"babysitting-help","minutes":30}]}""".formatted(hyderabad))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NO_PROFESSIONAL"));
    }

    @Test
    void bookingACartNeedsACustomerAndTheirOwnAddressInTheCity() throws Exception {
        String items = "\"items\":[{\"serviceId\":\"utensils\",\"minutes\":30}]";
        send(post("/api/v1/cart/bookings"), null, "{\"addressId\":\"x\"," + items + "}")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("SIGN_IN_REQUIRED"));
        String partner = signIn("PARTNER", "9000000003");
        send(post("/api/v1/cart/bookings"), partner, "{\"addressId\":\"x\"," + items + "}")
                .andExpect(status().isForbidden());

        String customer = signIn("CUSTOMER", "9822200041");
        String pune = address(customer, """
                {"label":"HOME","house":"Flat 1","area":"Baner","pincode":"411045"}""");
        send(post("/api/v1/cart/bookings"), customer, "{" + items + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.addressId").isString());
        send(post("/api/v1/cart/bookings"), customer, "{\"addressId\":\"%s\",\"city\":\"bengaluru\",%s}"
                .formatted(pune, items))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.city").value("This address is in Pune: switch the city to Pune to book there"));
        String stranger = signIn("CUSTOMER", "9822200042");
        send(post("/api/v1/cart/bookings"), stranger, "{\"addressId\":\"%s\",%s}".formatted(pune, items))
                .andExpect(status().isNotFound());
        send(post("/api/v1/cart/bookings"), customer, """
                {"addressId":"%s","items":[{"serviceId":"hourly-help","minutes":240},
                 {"serviceId":"utensils","minutes":30}]}""".formatted(pune))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.items").value(startsWith("One visit can be up to 240 mins")));
    }
}
