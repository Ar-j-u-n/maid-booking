package com.example.maidbooking.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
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
 * A professional's ID photo and references for review, an admin reviewing them, and an admin changing a
 * professional's hours and prices.
 */
@SpringBootTest(properties = {"auth.enforce=true", "auth.admin-mobiles=9000000090",
        "partner.documents-dir=${java.io.tmpdir}/maid-booking-documents-test"})
@AutoConfigureMockMvc
@DirtiesContext
class PartnerPapersApiTest {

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
    LiveUpdates live;

    private static final String APPLICATION = """
            {"name":"Rekha Iyer","gender":"FEMALE","locality":"Indiranagar","experienceYears":4,
             "languages":["Tamil"],"bio":"Careful.","days":["MONDAY","TUESDAY"],"from":"08:00","to":"18:00",
             "services":{"CLEANING":429}}""";

    /** A PNG's signature and enough bytes after it: the server checks the type by these, not by decoding. */
    private static byte[] png(int size) {
        byte[] bytes = new byte[size];
        byte[] signature = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(signature, 0, bytes, 0, signature.length);
        Arrays.fill(bytes, signature.length, size, (byte) 7);
        return bytes;
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, String body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    private ResultActions upload(String token, String type, byte[] bytes) throws Exception {
        return mvc.perform(put("/api/v1/partners/me/papers/id-photo").header("Authorization", "Bearer " + token)
                .contentType(type).content(bytes));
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

    @Test
    void aNewProfessionalSendsAnIdPhotoAndReferencesAndAnAdminReviewsThem() throws Exception {
        String rekha = signIn("PARTNER", "9000000124");
        send(get("/api/v1/partners/me/papers"), rekha, null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPLY_FIRST"));
        String maidId = JsonPath.read(body(send(post("/api/v1/partners/applications"), rekha, APPLICATION)
                .andExpect(status().isOk())), "$.professional.id");
        send(get("/api/v1/partners/me/papers"), rekha, null)
                .andExpect(jsonPath("$.idPhoto").doesNotExist())
                .andExpect(jsonPath("$.canChange").value(true))
                .andExpect(jsonPath("$.maxReferences").value(2));

        // Only JPEG and PNG, checked by the bytes; within 5 MB.
        upload(rekha, "image/gif", png(500)).andExpect(status().isBadRequest());
        byte[] gif = "GIF89a".getBytes();
        upload(rekha, "image/png", Arrays.copyOf(gif, 500)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.photo").value("Choose a JPEG or PNG photo"));
        upload(rekha, "image/png", png(5 * 1024 * 1024 + 1)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.photo").value("Choose a photo under 5 MB"));
        upload(rekha, "image/png", png(40)).andExpect(status().isBadRequest());
        byte[] photo = png(2048);
        upload(rekha, "image/png", photo)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idPhoto.contentType").value("image/png"))
                .andExpect(jsonPath("$.idPhoto.size").value(2048))
                .andExpect(jsonPath("$.idPhoto.storageKey").doesNotExist());

        send(put("/api/v1/partners/me/papers/references"), rekha,
                "{\"references\":[{\"name\":\"Meena\",\"mobile\":\"98765\"}]}")
                .andExpect(status().isBadRequest());
        send(put("/api/v1/partners/me/papers/references"), rekha,
                "{\"references\":[{\"name\":\"Rekha Iyer\",\"mobile\":\"9000000124\"}]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.references").value("A reference has to be someone else, not your own number"));
        send(put("/api/v1/partners/me/papers/references"), rekha, """
                {"references":[{"name":"A One","mobile":"9876500001"},{"name":"B Two","mobile":"9876500002"},
                               {"name":"C Three","mobile":"9876500003"}]}""")
                .andExpect(status().isBadRequest());
        send(put("/api/v1/partners/me/papers/references"), rekha, """
                {"references":[{"name":"Meena Rao","mobile":"+91 98765 01234"},{"name":"Suresh K","mobile":"9876501235"}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.references[0].mobile").value("9876501234"))
                .andExpect(jsonPath("$.references.length()").value(2));

        // The admin sees the papers and the photo itself, which is never cached; the look is logged.
        String admin = signIn("ADMIN", "9000000090");
        send(get("/api/v1/admin/partners/" + maidId + "/papers"), admin, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idPhoto.contentType").value("image/png"))
                .andExpect(jsonPath("$.references[1].name").value("Suresh K"))
                .andExpect(jsonPath("$.upiId").doesNotExist());
        mvc.perform(get("/api/v1/admin/partners/" + maidId + "/papers/id-photo").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "image/png"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(photo));
        send(get("/api/v1/admin/audit").param("targetId", maidId), admin, null)
                .andExpect(jsonPath("$[*].action", hasItem("PARTNER_ID_PHOTO_VIEWED")));
        // Nobody else gets the photo: not the professional's own token, not someone signed out.
        send(get("/api/v1/admin/partners/" + maidId + "/papers/id-photo"), rekha, null).andExpect(status().isForbidden());
        send(get("/api/v1/admin/partners/" + maidId + "/papers/id-photo"), null, null).andExpect(status().isUnauthorized());

        // Once approved, the papers are kept as they were reviewed.
        send(post("/api/v1/admin/partners/" + maidId + "/status"), admin, "{\"status\":\"APPROVED\"}")
                .andExpect(status().isOk());
        send(get("/api/v1/partners/me/papers"), rekha, null).andExpect(jsonPath("$.canChange").value(false));
        upload(rekha, "image/png", png(1000)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PAPERS_LOCKED"));
    }

    @Test
    void anAdminChangesAProfessionalsHoursWithAReasonAndTheirAppHearsAtOnce() throws Exception {
        String admin = signIn("ADMIN", "9000000090");
        LinkedBlockingQueue<LiveUpdates.Event> heard = new LinkedBlockingQueue<>();
        try (LiveUpdates.Subscription ignored = live.subscribe(List.of(LiveUpdates.maid("pro-lakshmi")), heard::add)) {
            String schedule = """
                    {"days":["MONDAY","WEDNESDAY"],"from":"09:00","to":"17:30","services":{"CLEANING":450},
                     "openToBoosts":true%s}""";
            send(put("/api/v1/admin/partners/pro-lakshmi/schedule"), admin, schedule.formatted(""))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.reason").exists());
            send(put("/api/v1/admin/partners/pro-lakshmi/schedule"), admin,
                    schedule.formatted(",\"from\":\"09:10\",\"reason\":\"x\"")).andExpect(status().isBadRequest());
            send(put("/api/v1/admin/partners/pro-lakshmi/schedule"), admin,
                    schedule.formatted(",\"reason\":\"She asked on the phone\""))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.profile.serviceRates.CLEANING").value(450))
                    .andExpect(jsonPath("$.profile.openToBoosts").value(true));
            LiveUpdates.Event event = heard.poll(3, TimeUnit.SECONDS);
            assertThat(event).isEqualTo(new LiveUpdates.Event("profile", "pro-lakshmi"));
        }
        send(get("/api/v1/admin/audit").param("targetId", "pro-lakshmi"), admin, null)
                .andExpect(jsonPath("$[0].action").value("SCHEDULE_CHANGED"))
                .andExpect(jsonPath("$[0].detail.reason").value("She asked on the phone"));
    }
}
