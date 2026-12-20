package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.maidbooking.application.LiveBookingRepository;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.maid.TimeSlot;
import com.example.maidbooking.domain.booking.Dispatch;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.payment.PaymentStatus;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcBookingRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcMaidRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcPaymentRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcRuleSetRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcCatalogueRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcCouponRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcPassRepository;
import com.example.maidbooking.infrastructure.content.ClasspathContentSource;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.example.maidbooking.domain.catalogue.CatalogueItem;
import com.example.maidbooking.domain.catalogue.CatalogueVersion;
import com.example.maidbooking.domain.promo.Coupon;
import com.example.maidbooking.domain.promo.Pass;
import com.example.maidbooking.domain.rules.RuleSet;
import com.example.maidbooking.domain.rules.WalletRules;
import com.example.maidbooking.domain.wallet.Bucket;
import com.example.maidbooking.domain.wallet.EntryType;
import com.example.maidbooking.domain.wallet.LedgerEntry;
import com.example.maidbooking.domain.wallet.Referral;
import com.example.maidbooking.domain.wallet.Wallet;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcLedgerRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcReferralRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcAddressRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcWaitlistRepository;
import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.location.WaitlistEntry;
import com.example.maidbooking.domain.maid.MaidProfile;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import com.example.maidbooking.support.Fixtures;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The whole app on PostgreSQL: Flyway builds the schema, the demo catalogue is seeded, and a booking is
 * held, paid and cancelled over HTTP. Then fresh repositories, as after a restart, read it all back.
 *
 * <p>Needs the local test database ({@code maidbooking_test}, user {@code maid}); skipped when it isn't
 * running. Point it elsewhere with {@code TEST_DB_URL}.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:postgresql://localhost:5432/maidbooking_test}",
        "spring.datasource.username=maid",
        "spring.datasource.password=maid"})
@ActiveProfiles({"dev", "postgres"})
@AutoConfigureMockMvc
class PostgresStorageTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");

    @TestConfiguration
    static class FixedClock {
        @Bean
        @Primary
        Clock testClock() {
            return Clock.fixed(Fixtures.NOW, ZoneOffset.UTC);
        }
    }

    /** Skips the class without the database; otherwise starts from an empty schema. */
    @BeforeAll
    static void emptyDatabase() {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid")) {
            connection.createStatement().execute("drop schema public cascade; create schema public");
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BookingRepository bookings;

    private String token;

    private ResultActions post(String url, String key, String body) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(request);
    }

    /** The postgres profile enforces sign-in: sign in as a customer with the development code. */
    private String signIn(String mobile) throws Exception {
        String challenge = JsonPath.read(post("/api/v1/auth/code", null,
                        "{\"role\":\"CUSTOMER\",\"mobile\":\"" + mobile + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.challengeId");
        return JsonPath.read(post("/api/v1/auth/verify", null,
                        "{\"challengeId\":\"" + challenge + "\",\"code\":\"123456\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    @Test
    void bookingPaymentAndCancellationSurviveARestart() throws Exception {
        assertThat(((LiveBookingRepository) bookings).storage()).isInstanceOf(JdbcBookingRepository.class);

        mvc.perform(get("/api/v1/maids/search/day")
                        .param("locality", "Indiranagar").param("service", "CLEANING").param("date", "2027-01-05"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].maid.id").value("pro-lakshmi"));

        post("/api/v1/bookings", "pg-create-0", "{}").andExpect(status().isUnauthorized());
        token = signIn("9876543210");

        String id = JsonPath.read(post("/api/v1/bookings", "pg-create-1", """
                {"maidId":"pro-asha","customerId":"cust-9876543210","type":"SCHEDULED","service":"CLEANING",
                 "start":"2027-01-05T16:00:00+05:30","end":"2027-01-05T17:00:00+05:30",
                 "customer":{"name":"Priya Sharma","mobile":"9876543210","address":"Flat 4B, 12th Main, Indiranagar"}}
                """).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");

        mvc.perform(get("/api/v1/maids/pro-asha/slots").param("service", "CLEANING").param("date", "2027-01-05"))
                .andExpect(jsonPath("$.slots[?(@.start == '2027-01-05T10:30:00Z')]").isEmpty());

        post("/api/v1/bookings/" + id + "/payments", "pg-pay-1", """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"));
        post("/api/v1/bookings/" + id + "/cancellations", "pg-cancel-1", """
                {"scope":"SINGLE_OCCURRENCE"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRefunded").value(449.0));
        post("/api/v1/bookings/" + id + "/cancellations", "pg-cancel-1", """
                {"scope":"SINGLE_OCCURRENCE"}""")
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        StorageJson json = new StorageJson();
        Booking stored = new JdbcBookingRepository(jdbc, json).findById(id).orElseThrow();
        assertThat(stored.status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(stored.customer().name()).isEqualTo("Priya Sharma");
        String accountId = jdbc.queryForObject("select id from accounts where role = 'CUSTOMER'", String.class);
        assertThat(stored.customerId()).isEqualTo(accountId);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where action = 'BOOKING_CANCELLED'",
                Integer.class)).isEqualTo(1);
        assertThat(new JdbcPaymentRepository(jdbc, json).findByBookingId(id))
                .singleElement()
                .satisfies(p -> assertThat(p.status()).isEqualTo(PaymentStatus.REFUNDED));
        // Nine in Bengaluru, three in each of seven more cities, two applicants.
        assertThat(new JdbcMaidRepository(jdbc, json).findAll()).hasSize(32);
        assertThat(jdbc.queryForObject("select count(*) from idempotency_keys", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isPositive();

        // The rules the booking was sold under, read back whole: times, weekend days, tiers.
        assertThat(stored.ruleVersion()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select rule_version from bookings where id = ?", Integer.class, id)).isEqualTo(1);
        RuleSet rules = new JdbcRuleSetRepository(jdbc, json).findByVersion(1).orElseThrow();
        assertThat(rules).isEqualTo(RuleSet.standard());
    }

    @Test
    void catalogueVersionsRoundTripWholeAndTheNewestIsTheOneInForce() {
        StorageJson json = new StorageJson();
        JdbcCatalogueRepository versions = new JdbcCatalogueRepository(jdbc, json);
        jdbc.update("delete from catalogue_versions");
        Catalogue starting = new ClasspathContentSource().catalogue();
        CatalogueVersion first = new CatalogueVersion(1, Instant.EPOCH, "system", "Starting catalogue", starting);
        CatalogueItem mopping = starting.item("sweeping-mopping").orElseThrow();
        CatalogueVersion second = new CatalogueVersion(2, Instant.parse("2027-01-04T03:30:00Z"), "acc-admin", "Paused",
                starting.withService(new CatalogueItem(mopping.id(), mopping.name(), mopping.category(), mopping.skill(),
                        mopping.image(), mopping.badge(), mopping.rating(), mopping.ratingCount(), mopping.durations(),
                        mopping.defaultMinutes(), mopping.summary(), mopping.included(), mopping.excluded(),
                        mopping.steps(), mopping.faqs(), mopping.pairsWith(), true)));

        assertThat(versions.insert(first)).isTrue();
        assertThat(versions.insert(second)).isTrue();
        assertThat(versions.insert(second)).isFalse();
        assertThat(versions.latest()).contains(second);
        assertThat(versions.findAll()).containsExactly(second, first);
        assertThat(versions.latest().orElseThrow().catalogue().onSale().item("sweeping-mopping")).isEmpty();
    }

    @Test
    void couponsAreReplacedByCodeAndPassesListNewestFirst() {
        StorageJson json = new StorageJson();
        JdbcCouponRepository coupons = new JdbcCouponRepository(jdbc, json);
        JdbcPassRepository passes = new JdbcPassRepository(jdbc, json);
        jdbc.update("delete from coupons");
        jdbc.update("delete from passes");
        Instant at = Instant.parse("2027-01-04T03:30:00Z");
        Coupon half = new Coupon("HALF", "Half off", "", Coupon.Kind.PERCENT, 50, 150, 0, null, at.plusSeconds(86_400),
                true, 1, true, at, "acc-admin");
        Coupon off = new Coupon("HALF", "Half off", "", Coupon.Kind.PERCENT, 50, 150, 0, null, at.plusSeconds(86_400),
                true, 1, false, at, "acc-admin");

        coupons.save(half);
        coupons.save(off);
        assertThat(coupons.findByCode("HALF")).contains(off);
        assertThat(coupons.findAll()).containsExactly(off);

        Pass older = new Pass("pass-1", "cust-a", 3, 60, new BigDecimal("165.00"), at, at.plusSeconds(86_400),
                "UPI", "upi_ref_1");
        Pass newer = new Pass("pass-2", "cust-a", 3, 60, new BigDecimal("165.00"), at.plusSeconds(3_600),
                at.plusSeconds(90_000), "BALANCE", "balance:cust-a:k");
        passes.save(older);
        passes.save(newer);
        assertThat(passes.findByCustomer("cust-a")).containsExactly(newer, older);
        assertThat(passes.findByCustomer("cust-b")).isEmpty();
    }

    @Test
    void theLedgerRefusesARepeatedEventAndReferralsRoundTrip() {
        StorageJson json = new StorageJson();
        JdbcLedgerRepository ledger = new JdbcLedgerRepository(jdbc, json);
        Instant at = Instant.parse("2027-01-04T03:30:00Z");
        LedgerEntry cash = LedgerEntry.credit("pg-acc", Bucket.CASH, EntryType.TOP_UP, new BigDecimal("500.00"),
                "topup:k1", "Added with UPI", at, null);
        LedgerEntry bonus = LedgerEntry.credit("pg-acc", Bucket.BONUS, EntryType.TOP_UP_BONUS, new BigDecimal("25.00"),
                "topup-bonus:k1", "5% extra", at, at.plusSeconds(15 * 86_400));

        assertThat(ledger.append(List.of(cash, bonus))).isTrue();
        // Same references again, new ids: refused, and nothing of the pair is written.
        LedgerEntry again = LedgerEntry.credit("pg-acc", Bucket.CASH, EntryType.TOP_UP, new BigDecimal("500.00"),
                "topup:k1", "Added with UPI", at, null);
        LedgerEntry fresh = LedgerEntry.credit("pg-acc", Bucket.CASH, EntryType.TOP_UP, new BigDecimal("1.00"),
                "topup:k2", "", at, null);
        assertThat(ledger.append(List.of(fresh, again))).isFalse();

        assertThat(ledger.findByAccount("pg-acc")).containsExactlyInAnyOrder(cash, bonus);
        assertThat(ledger.findByReference("pg-acc", "topup-bonus:k1")).contains(bonus);
        Wallet wallet = Wallet.of("pg-acc", ledger.findByAccount("pg-acc"), at.plusSeconds(60));
        assertThat(wallet.total()).isEqualByComparingTo("525.00");

        JdbcReferralRepository referrals = new JdbcReferralRepository(jdbc, json);
        assertThat(referrals.saveCode("pg-acc", "ABC234")).isTrue();
        assertThat(referrals.saveCode("pg-other", "ABC234")).isFalse();
        assertThat(referrals.codeOf("pg-acc")).contains("ABC234");
        assertThat(referrals.ownerOfCode("ABC234")).contains("pg-acc");
        Referral referral = new Referral("ABC234", "pg-acc", "pg-friend", at, null);
        assertThat(referrals.insert(referral)).isTrue();
        assertThat(referrals.insert(referral)).isFalse();
        referrals.update(referral.rewarded(at.plusSeconds(3600)));
        assertThat(referrals.findByReferee("pg-friend")).contains(referral.rewarded(at.plusSeconds(3600)));
        assertThat(referrals.findByReferrer("pg-acc")).hasSize(1);

        // A rule version keeps its wallet rules.
        WalletRules generous = new WalletRules(List.of(500, 1000, 2000), 100, 20000, 10, 500, 30, 50, 150, 75, 45);
        RuleSet standard = RuleSet.standard();
        RuleSet custom = new RuleSet(2, standard.effectiveFrom(), standard.createdAt(), "admin", "Bigger top-ups",
                standard.pricing(), standard.slots(), standard.cancellation(), standard.partner(), generous);
        assertThat(json.read(json.write(custom), RuleSet.class).wallet()).isEqualTo(generous);
    }

    @Test
    void aCartBookingKeepsItsTasksAndOlderRowsReadWithoutThem() throws Exception {
        token = signIn("9845099001");
        String addressId = JsonPath.read(post("/api/v1/me/addresses", null, """
                        {"label":"OTHER","name":"Studio","house":"Flat 6","area":"Adyar","pincode":"600020"}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Studio"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String id = JsonPath.read(post("/api/v1/cart/bookings", "pg-cart-1", """
                        {"addressId":"%s","items":[{"serviceId":"sweeping-mopping","minutes":30},
                         {"serviceId":"utensils","minutes":60}],"mode":"SCHEDULED",
                         "start":"2027-01-05T10:00:00+05:30"}""".formatted(addressId))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        post("/api/v1/bookings/" + id + "/payments", "pg-cart-pay-1", """
                {"method":"UPI","details":{"vpa":"maidondemand.demo@okbank"}}""").andExpect(status().isCreated());
        token = null;

        StorageJson json = new StorageJson();
        Booking stored = new JdbcBookingRepository(jdbc, json).findById(id).orElseThrow();
        assertThat(stored.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(stored.tasks()).extracting(t -> t.serviceId() + ":" + t.minutes() + ":" + t.skill())
                .containsExactly("sweeping-mopping:30:CLEANING", "utensils:60:DISHWASHING");
        // 47 + 79 + 5 = 131, plus 5% GST.
        assertThat(stored.activeTotal()).isEqualByComparingTo("137.55");
        assertThat(new JdbcAddressRepository(jdbc, json).findById(addressId).orElseThrow().name())
                .isEqualTo("Studio");
        // The rule set stored before the service fee existed reads with the standard fee.
        assertThat(new JdbcRuleSetRepository(jdbc, json).findByVersion(1).orElseThrow().pricing().serviceFee())
                .isEqualByComparingTo("5");

        // A booking row from before the cart has no tasks.
        String older = json.write(stored).replaceAll(",\\s*\"tasks\":\\[[^\\]]*\\]", "");
        assertThat(older).doesNotContain("tasks");
        assertThat(json.read(older, Booking.class).tasks()).isEmpty();

        // Handed on to someone else: the row's professional changes too, so the new one is busy then and the old
        // one free. A row from before hand-ons reads as never handed on.
        String before = stored.maidId();
        Booking moved = bookings.save(stored.reassignTo("pro-handed-on", Fixtures.NOW));
        TimeSlot visit = moved.soleOccurrence().slot();
        assertThat(jdbc.queryForObject("select maid_id from bookings where id = ?", String.class, id))
                .isEqualTo("pro-handed-on");
        assertThat(bookings.findActiveSlots("pro-handed-on", visit, Fixtures.NOW)).containsExactly(visit);
        assertThat(bookings.findActiveSlots(before, visit, Fixtures.NOW)).isEmpty();
        assertThat(bookings.findById(id).orElseThrow().dispatch().passedOver()).containsExactly(before);
        String withoutDispatch = json.write(stored).replaceAll(",\\s*\"dispatch\":\\{[^}]*\\}", "");
        assertThat(withoutDispatch).doesNotContain("dispatch");
        assertThat(json.read(withoutDispatch, Booking.class).dispatch()).isEqualTo(Dispatch.NONE);
    }

    @Test
    void addressesAndTheWaitlistRoundTripAndProfessionalsWithoutACityReadAsBengaluru() {
        StorageJson json = new StorageJson();
        Instant at = Instant.parse("2027-01-04T03:30:00Z");
        JdbcAddressRepository addresses = new JdbcAddressRepository(jdbc, json);
        Address home = Address.create("pg-cust", AddressLabel.HOME, "Flat 2", "Test Road", "Andheri West", null,
                null, "400053", 19.1364, 72.8296, at);
        Address work = Address.create("pg-cust", AddressLabel.WORK, "Floor 3", null, "Indiranagar", null,
                "bengaluru", "560038", null, null, at.plusSeconds(60));
        addresses.save(home);
        addresses.save(work);
        addresses.save(Address.create("pg-other", null, "House 7", null, "Powai", null, null, "400076", null, null,
                at));
        assertThat(addresses.findByAccountId("pg-cust")).containsExactly(home, work);
        Address moved = home.replacedBy(AddressLabel.OTHER, "Flat 2", null, "Powai", null, null, "400076", null,
                null, at.plusSeconds(120));
        addresses.save(moved);
        assertThat(addresses.findById(home.id())).contains(moved);
        addresses.delete(work.id());
        assertThat(addresses.findByAccountId("pg-cust")).containsExactly(moved);
        addresses.deleteByAccountId("pg-cust");
        assertThat(addresses.findByAccountId("pg-cust")).isEmpty();
        assertThat(addresses.findByAccountId("pg-other")).hasSize(1);

        JdbcWaitlistRepository waitlist = new JdbcWaitlistRepository(jdbc, json);
        WaitlistEntry jaipur = WaitlistEntry.create("Jaipur", "302001", "9811100011", null, at);
        WaitlistEntry shimla = WaitlistEntry.create("Shimla", null, null, null, at.plusSeconds(1));
        waitlist.save(jaipur);
        waitlist.save(shimla);
        assertThat(waitlist.findAll()).containsExactly(jaipur, shimla);
        assertThat(jdbc.queryForList("select city_key from waitlist order by created_at", String.class))
                .containsExactly("jaipur", "shimla");

        // A row stored before cities existed.
        JdbcMaidRepository maids = new JdbcMaidRepository(jdbc, json);
        String older = json.write(maids.findById("pro-geetha").orElseThrow().withDetails("Demo Older Record",
                "HSR Layout", MaidProfile.EMPTY)).replace(",\"city\":\"bengaluru\"", "");
        jdbc.update("insert into maids (id, mobile, data) values ('pg-older', null, ?::jsonb)",
                older.replace("\"pro-geetha\"", "\"pg-older\""));
        assertThat(maids.findById("pg-older").orElseThrow().city()).isEqualTo("bengaluru");
        jdbc.update("delete from maids where id = 'pg-older'");
    }
}
