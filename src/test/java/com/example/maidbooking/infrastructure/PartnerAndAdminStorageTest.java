package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.admin.AdminMember;
import com.example.maidbooking.domain.admin.AdminRole;
import com.example.maidbooking.domain.partner.PayoutAccount;
import com.example.maidbooking.domain.partner.ReviewPapers;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcAdminMemberRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcPayoutAccountRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcReviewPapersRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Admin roles, review papers and payout UPI IDs on PostgreSQL, in a schema of their own built by the real
 * migrations. Needs the local test database ({@code TEST_DB_URL}); skipped when it isn't running.
 */
class PartnerAndAdminStorageTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");
    private static final String SCHEMA = "partner_admin_storage";
    private static final Instant AT = Instant.parse("2027-01-04T03:30:00Z");

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void schema() {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid")) {
            connection.createStatement().execute("drop schema if exists " + SCHEMA + " cascade");
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
        DriverManagerDataSource source = new DriverManagerDataSource(URL, "maid", "maid");
        Flyway.configure().dataSource(source).schemas(SCHEMA).defaultSchema(SCHEMA)
                .locations("classpath:db/migration").load().migrate();
        source.setSchema(SCHEMA);
        jdbc = new JdbcTemplate(source);
    }

    @Test
    void anAdminsRoleIsReplacedAndRemoved() {
        JdbcAdminMemberRepository members = new JdbcAdminMemberRepository(jdbc);
        members.save(new AdminMember("acc-1", AdminRole.SUPPORT, "acc-owner", AT));
        members.save(new AdminMember("acc-1", AdminRole.FINANCE, "acc-owner", AT.plusSeconds(60)));
        members.save(new AdminMember("acc-2", AdminRole.OWNER, null, AT.plusSeconds(120)));

        assertThat(members.findByAccount("acc-1")).contains(new AdminMember("acc-1", AdminRole.FINANCE, "acc-owner",
                AT.plusSeconds(60)));
        assertThat(members.findAll()).extracting(AdminMember::accountId).containsExactly("acc-1", "acc-2");
        members.delete("acc-1");
        assertThat(members.findByAccount("acc-1")).isEmpty();
    }

    @Test
    void papersAndUpiIdsAreKeptPerProfessional() {
        JdbcReviewPapersRepository papers = new JdbcReviewPapersRepository(jdbc, new StorageJson());
        ReviewPapers first = ReviewPapers.none("pro-1").withIdPhoto(
                new ReviewPapers.IdPhoto("0123456789abcdef0123456789abcdef", "image/png", 2048, AT), AT);
        ReviewPapers second = first.withReferences(List.of(new ReviewPapers.Reference("Meena Rao", "9876501234")),
                AT.plusSeconds(60));
        papers.save(first);
        papers.save(second);
        assertThat(papers.findByMaid("pro-1")).contains(second);
        assertThat(papers.findByMaid("pro-2")).isEmpty();

        JdbcPayoutAccountRepository upi = new JdbcPayoutAccountRepository(jdbc);
        upi.save(new PayoutAccount("pro-1", "asha@okbank", AT));
        upi.save(new PayoutAccount("pro-1", "asha.k@okicici", AT.plusSeconds(60)));
        assertThat(upi.findByMaid("pro-1")).contains(new PayoutAccount("pro-1", "asha.k@okicici", AT.plusSeconds(60)));
        assertThat(upi.findByMaid("pro-2")).isEmpty();
    }
}
