package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.ImageBytes;
import com.example.maidbooking.application.VisitPhotoService;
import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.application.port.VisitPhotoStore;
import com.example.maidbooking.domain.account.AuditEntry;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.example.maidbooking.support.TestPhotos;
import com.jayway.jsonpath.JsonPath;
import java.awt.Color;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
 * Visit photos and honest locations over HTTP, with production's rules: one before photo to start, one after photo to
 * finish, two of each at most here, mocked arrivals and far ones refused. Asha (pro-asha) signs in as 9000000001,
 * Lakshmi as 9000000002; each test uses its own customer and day.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000096",
        "visit-photos.min-before=1", "visit-photos.min-after=1", "visit-photos.max-per-kind=2",
        "visit-integrity.mocked-location.on-the-way=record", "visit-integrity.mocked-location.arrived=block",
        "visit-integrity.mocked-location.location=block", "visit-integrity.far-arrival=block"})
@AutoConfigureMockMvc
@DirtiesContext
class VisitPhotoApiTest {

    private static final String UPI = "\"method\":\"UPI\",\"details\":{\"vpa\":\"maidondemand.demo@okbank\"}";
    private static final String HOME = "\"lat\":12.9719,\"lng\":77.6412";
    /** About 25 m from the door, and about 4.5 km away. */
    private static final String AT_THE_DOOR = "{\"lat\":12.9721,\"lng\":77.6413,\"accuracyMeters\":10,\"mocked\":false}";
    private static final String ACROSS_TOWN = "{\"lat\":12.9352,\"lng\":77.6245,\"accuracyMeters\":10}";
    private static final String PHONE = "TestMaker Phone 1";
    private static final String INSTALL = "00000000-0000-4000-8000-000000000001";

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
    VisitPhotoService photos;

    @Autowired
    AuditLog auditLog;

    @Autowired
    VisitPhotoStore store;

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

    /** One sign-in per number for the whole class: the clock moves back between tests, which codes don't allow. */
    private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();

    private String signIn(String role, String mobile) throws Exception {
        String token = TOKENS.get(mobile);
        if (token == null) {
            clock.advance(Duration.ofSeconds(31));
            String challenge = JsonPath.read(body(send(post("/api/v1/auth/code"), null,
                    "{\"role\":\"%s\",\"mobile\":\"%s\"}".formatted(role, mobile)).andExpect(status().isCreated())),
                    "$.challengeId");
            token = JsonPath.read(body(send(post("/api/v1/auth/verify"), null,
                    "{\"challengeId\":\"%s\",\"code\":\"123456\"}".formatted(challenge))
                    .andExpect(status().isOk())), "$.token");
            TOKENS.put(mobile, token);
        }
        return token;
    }

    private void at(String istTime) {
        clock.set(OffsetDateTime.parse(istTime + ":00+05:30").toInstant());
    }

    /** A paid visit with Asha at a home with a map point, accepted. {bookingId, occurrenceId, startCode}. */
    private String[] booked(String customer, String mobile, String asha, String day, String key) throws Exception {
        at("2027-01-04T09:00");
        String made = body(send(post("/api/v1/bookings"), customer, """
                {"maidId":"pro-asha","type":"SCHEDULED","service":"CLEANING",
                 "start":"%sT10:00:00+05:30","end":"%sT11:00:00+05:30",
                 "customer":{"name":"Demo Customer","mobile":"%s","address":"Flat 2, Test Road, Indiranagar, Bengaluru 560038",%s}}"""
                .formatted(day, day, mobile, HOME)).andExpect(status().isCreated()));
        String id = JsonPath.read(made, "$.id");
        send(post("/api/v1/bookings/" + id + "/payments").header("Idempotency-Key", key), customer, "{" + UPI + "}")
                .andExpect(status().isCreated());
        send(post("/api/v1/bookings/" + id + "/acceptance"), asha, null).andExpect(status().isOk());
        return new String[] {id, JsonPath.read(made, "$.occurrences[0].id"), JsonPath.read(made, "$.startCode")};
    }

    /** On the visit's day, Asha sets off and arrives at the door. */
    private void arrive(String asha, String visit, String day) throws Exception {
        at(day + "T09:40");
        send(post(visit + "/on-the-way"), asha, AT_THE_DOOR).andExpect(status().isOk());
        send(post(visit + "/arrived"), asha, AT_THE_DOOR).andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder photo(String visit, String kind, byte[] bytes) {
        return post(visit + "/photos").param("kind", kind).contentType("image/jpeg").content(bytes)
                .header("X-Client-App", "partner").header("X-Install-Id", INSTALL)
                .header("X-Client-Device", PHONE);
    }

    private static byte[] picture() {
        return TestPhotos.jpeg(640, 480, Color.WHITE);
    }

    @Test
    void beforePhotosAreTakenAtTheDoorAndAfterPhotosDuringTheVisitAndEachStepWaitsForThem() throws Exception {
        String customer = signIn("CUSTOMER", "9845088401");
        String asha = signIn("PARTNER", "9000000001");
        String[] b = booked(customer, "9845088401", asha, "2027-01-11", "vp-pay-1");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        String code = "{\"code\":\"" + b[2] + "\"}";

        at("2027-01-11T09:40");
        send(photo(visit, "BEFORE", picture()), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_NOT_NOW"));
        arrive(asha, visit, "2027-01-11");

        send(post(visit + "/start"), asha, code)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BEFORE_PHOTOS_NEEDED"));
        send(photo(visit, "AFTER", picture()), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_NOT_NOW"));
        send(photo(visit, "BEFORE", picture()), asha, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.before", hasSize(1)))
                .andExpect(jsonPath("$.before[0].kind").value("BEFORE"))
                .andExpect(jsonPath("$.before[0].url", startsWith("/api/v1/visit-photos/")))
                .andExpect(jsonPath("$.before[0].stamp").value(nullValue()))
                .andExpect(jsonPath("$.after", hasSize(0)))
                .andExpect(jsonPath("$.minBefore").value(1))
                .andExpect(jsonPath("$.maxPerKind").value(2));

        send(post(visit + "/start"), asha, code).andExpect(status().isOk());
        send(photo(visit, "BEFORE", picture()), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_NOT_NOW"));
        send(post(visit + "/complete"), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AFTER_PHOTOS_NEEDED"));
        send(photo(visit, "AFTER", picture()), asha, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.after", hasSize(1)));
        send(post(visit + "/complete"), asha, null).andExpect(status().isOk());
        // Finishing again is harmless; the photos are closed now.
        send(post(visit + "/complete"), asha, null).andExpect(status().isOk());
        send(photo(visit, "AFTER", picture()), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_NOT_NOW"));
    }

    @Test
    void onlyPicturesWithinTheLimitsAreTakenAndARetakeIsAllowedWhileThePhaseIsOpen() throws Exception {
        String customer = signIn("CUSTOMER", "9845088402");
        String asha = signIn("PARTNER", "9000000001");
        String[] b = booked(customer, "9845088402", asha, "2027-01-12", "vp-pay-2");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        arrive(asha, visit, "2027-01-12");

        send(post(visit + "/photos").param("kind", "BEFORE").contentType("text/plain")
                .content("not a photo".getBytes(StandardCharsets.UTF_8)), asha, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.photo").exists());
        byte[] pretend = new byte[400];
        send(photo(visit, "BEFORE", pretend), asha, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.photo").value("Choose a JPEG or PNG photo"));
        byte[] huge = new byte[2 * 1024 * 1024 + 1];
        System.arraycopy(picture(), 0, huge, 0, 3);
        send(photo(visit, "BEFORE", huge), asha, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.photo").value("Choose a photo under 2 MB"));
        send(post(visit + "/photos").contentType("image/jpeg").content(picture()), asha, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.kind").exists());

        send(photo(visit, "BEFORE", picture()), asha, null).andExpect(status().isCreated());
        String two = body(send(photo(visit, "BEFORE", picture()), asha, null).andExpect(status().isCreated()));
        send(photo(visit, "BEFORE", picture()), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_LIMIT"));

        String first = JsonPath.read(two, "$.before[0].id");
        send(delete(visit + "/photos/" + first), asha, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.before", hasSize(1)));
        send(delete(visit + "/photos/" + first), asha, null).andExpect(status().isNotFound());
        String retaken = body(send(photo(visit, "BEFORE", picture()), asha, null).andExpect(status().isCreated()));

        send(post(visit + "/start"), asha, "{\"code\":\"" + b[2] + "\"}").andExpect(status().isOk());
        send(delete(visit + "/photos/" + JsonPath.read(retaken, "$.before[0].id")), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PHOTO_NOT_NOW"));
    }

    @Test
    void theCustomerTheProfessionalAndAdminsSeeThePhotosAndNobodyElseLearnsTheyExist() throws Exception {
        String customer = signIn("CUSTOMER", "9845088403");
        String stranger = signIn("CUSTOMER", "9845088404");
        String asha = signIn("PARTNER", "9000000001");
        String lakshmi = signIn("PARTNER", "9000000002");
        String admin = signIn("ADMIN", "9000000096");
        String[] b = booked(customer, "9845088403", asha, "2027-01-13", "vp-pay-3");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        arrive(asha, visit, "2027-01-13");
        send(photo(visit, "BEFORE", picture()), asha, null).andExpect(status().isCreated());

        send(get(visit + "/photos"), stranger, null).andExpect(status().isNotFound());
        send(get(visit + "/photos"), lakshmi, null).andExpect(status().isNotFound());
        send(photo(visit, "BEFORE", picture()), lakshmi, null).andExpect(status().isNotFound());

        send(get("/api/v1/bookings/" + b[0]), customer, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences[0].photos.before", hasSize(1)))
                .andExpect(jsonPath("$.occurrences[0].photos.before[0].url", startsWith("/api/v1/visit-photos/")))
                .andExpect(jsonPath("$.occurrences[0].photos.before[0].stamp").value(nullValue()));
        send(get(visit + "/photos"), customer, null).andExpect(jsonPath("$.before", hasSize(1)));
        send(get("/api/v1/partners/pro-asha/jobs"), asha, null)
                .andExpect(jsonPath("$[?(@.bookingId == '" + b[0] + "')].photos.before[0].kind").value("BEFORE"));
        // Admins get the stamp's facts, and still never the start code from the portal's own view of it.
        send(get("/api/v1/admin/bookings/" + b[0]), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.booking.occurrences[0].photos.before[0].stamp.device").value(PHONE))
                .andExpect(jsonPath("$.booking.occurrences[0].photos.before[0].stamp.mocked").value(false))
                .andExpect(jsonPath("$.booking.occurrences[0].photos.before[0].stamp.lat").value(nullValue()));
    }

    @Test
    void aLinkOpensTheStampedPictureWithoutSignInUntilItRunsOut() throws Exception {
        String customer = signIn("CUSTOMER", "9845088405");
        String asha = signIn("PARTNER", "9000000001");
        String[] b = booked(customer, "9845088405", asha, "2027-01-14", "vp-pay-4");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        arrive(asha, visit, "2027-01-14");
        byte[] taken = TestPhotos.withMetadata(picture());
        String view = body(send(photo(visit, "BEFORE", taken).param("lat", "12.9721").param("lng", "77.6413"), asha,
                null).andExpect(status().isCreated()));
        String url = JsonPath.read(view, "$.before[0].url");

        byte[] served = mvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/jpeg"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(ImageBytes.typeOf(served)).isEqualTo(ImageBytes.JPEG);
        assertThat(new String(served, StandardCharsets.ISO_8859_1)).doesNotContain(TestPhotos.SECRET);
        assertThat(TestPhotos.read(served).getWidth()).isEqualTo(640);
        assertThat(served).isNotEqualTo(taken);

        mvc.perform(get(url.replace("signature=", "signature=x"))).andExpect(status().isNotFound());
        mvc.perform(get(url.replaceAll("visit-photos/[^?]+", "visit-photos/someone-else"))).andExpect(status().isNotFound());
        clock.advance(Duration.ofMinutes(25));
        mvc.perform(get(url)).andExpect(status().isNotFound());
    }

    @Test
    void theStampsFactsAreKeptAndAMockedOrFarReadingIsMarkedOnThePhoto() throws Exception {
        String customer = signIn("CUSTOMER", "9845088406");
        String asha = signIn("PARTNER", "9000000001");
        String admin = signIn("ADMIN", "9000000096");
        String[] b = booked(customer, "9845088406", asha, "2027-01-15", "vp-pay-5");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        arrive(asha, visit, "2027-01-15");

        // No device header: the photo says so. A mocked reading across town is taken, and flagged.
        send(post(visit + "/photos").param("kind", "BEFORE").param("lat", "12.9352").param("lng", "77.6245")
                .param("accuracyMeters", "8").param("mocked", "true").contentType("image/png")
                .content(TestPhotos.png(300, 200)), asha, null)
                .andExpect(status().isCreated());

        send(get(visit + "/photos"), admin, null)
                .andExpect(jsonPath("$.before[0].stamp.device").value("Unknown device"))
                .andExpect(jsonPath("$.before[0].stamp.mocked").value(true))
                .andExpect(jsonPath("$.before[0].stamp.far").value(true))
                .andExpect(jsonPath("$.before[0].stamp.lat").value(12.9352))
                .andExpect(jsonPath("$.before[0].stamp.accuracyMeters").value(8.0))
                .andExpect(jsonPath("$.before[0].stamp.takenAt").value("2027-01-15T04:10:00Z"))
                .andExpect(jsonPath("$.before[0].width").value(300));
        assertThat(auditLog.recent(20, b[0], null)).extracting(AuditEntry::action).contains("VISIT_PHOTO_ADDED");
    }

    @Test
    void aMockedOrFarArrivalIsRefusedAndMockedPointsAreRecordedOrRefusedAsConfigured() throws Exception {
        String customer = signIn("CUSTOMER", "9845088407");
        String asha = signIn("PARTNER", "9000000001");
        String[] b = booked(customer, "9845088407", asha, "2027-01-16", "vp-pay-6");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        String faked = AT_THE_DOOR.replace("\"mocked\":false", "\"mocked\":true");

        at("2027-01-16T09:30");
        send(post(visit + "/on-the-way"), asha, faked).andExpect(status().isOk());
        assertThat(auditLog.recent(20, b[0], null)).extracting(AuditEntry::action).contains("MOCK_LOCATION");
        send(post(visit + "/location"), asha, faked)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MOCK_LOCATION"));
        send(post(visit + "/location"), asha, ACROSS_TOWN).andExpect(status().isNoContent());

        send(post(visit + "/arrived"), asha, faked)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MOCK_LOCATION"));
        send(post(visit + "/arrived"), asha, ACROSS_TOWN)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TOO_FAR_TO_ARRIVE"));
        send(post(visit + "/arrived"), asha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LOCATION_NEEDED"));
        send(post(visit + "/arrived"), asha, AT_THE_DOOR)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress[0].step").value("ARRIVED"));
    }

    @Test
    void photosAreDeletedOnceTheyAreOlderThanTheKeepingTime() throws Exception {
        String customer = signIn("CUSTOMER", "9845088408");
        String asha = signIn("PARTNER", "9000000001");
        String[] b = booked(customer, "9845088408", asha, "2027-01-18", "vp-pay-7");
        String visit = "/api/v1/bookings/" + b[0] + "/occurrences/" + b[1];
        arrive(asha, visit, "2027-01-18");
        send(photo(visit, "BEFORE", picture()), asha, null).andExpect(status().isCreated());

        // Other tests' photos are older still, so only this visit's are counted here.
        // Sign-in tokens don't last 90 days, so the store is checked directly.
        clock.advance(Duration.ofDays(89));
        photos.sweep();
        assertThat(store.ofOccurrence(b[1])).hasSize(1);

        clock.advance(Duration.ofDays(2));
        assertThat(photos.sweep()).isPositive();
        assertThat(store.ofOccurrence(b[1])).isEmpty();
    }
}
