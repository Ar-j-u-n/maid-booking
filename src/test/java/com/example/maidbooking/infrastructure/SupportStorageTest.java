package com.example.maidbooking.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.support.CaseStatus;
import com.example.maidbooking.domain.support.Outcome;
import com.example.maidbooking.domain.support.Resolution;
import com.example.maidbooking.domain.support.SupportCase;
import com.example.maidbooking.domain.support.SupportKind;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcSupportCaseRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import com.example.maidbooking.support.Fixtures;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Reports on PostgreSQL, through the V8 migration, in a schema of their own (support_test) so the app-wide storage
 * test's schema is left alone. Skipped when the local test database isn't running ({@code TEST_DB_URL}).
 */
class SupportStorageTest {

    private static final String URL = System.getenv().getOrDefault("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/maidbooking_test");
    private static final String SCHEMA = "support_test";

    private JdbcSupportCaseRepository repository;

    @BeforeEach
    void freshSchema() throws IOException {
        try (Connection connection = DriverManager.getConnection(URL, "maid", "maid")) {
            connection.createStatement().execute("drop schema if exists " + SCHEMA + " cascade; create schema "
                    + SCHEMA);
        } catch (SQLException e) {
            Assumptions.abort("PostgreSQL test database not available: " + e.getMessage());
        }
        DriverManagerDataSource source = new DriverManagerDataSource(URL + "?currentSchema=" + SCHEMA, "maid", "maid");
        JdbcTemplate jdbc = new JdbcTemplate(source);
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/V8__support.sql")) {
            jdbc.execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        repository = new JdbcSupportCaseRepository(jdbc, new StorageJson());
    }

    @Test
    void aReportIsReadBackWholeAndSettlingItReplacesIt() {
        SupportCase older = repository.save(SupportCase.open("b-1", "o-1", "cust-1", "maid-1", SupportKind.DAMAGE,
                "A vase was broken.", new BigDecimal("2500.00"), null, Fixtures.NOW, "k-1"));
        SupportCase newer = repository.save(SupportCase.open("b-2", "o-2", "cust-1", "maid-1", SupportKind.NO_SHOW,
                null, null, RefundDestination.BALANCE, Fixtures.NOW.plusSeconds(60), null));

        assertThat(repository.findById(older.id())).contains(older);
        assertThat(repository.findByCustomer("cust-1")).extracting(SupportCase::id)
                .containsExactly(newer.id(), older.id());
        assertThat(repository.findByBooking("b-2")).containsExactly(newer);

        SupportCase settled = repository.save(older.resolve(new Resolution(Outcome.DAMAGE_COVER,
                new BigDecimal("2000.00"), null, "Covered", Fixtures.NOW.plusSeconds(120), "admin-1")));

        assertThat(repository.findAll()).hasSize(2);
        assertThat(repository.findById(older.id())).hasValueSatisfying(c -> {
            assertThat(c.status()).isEqualTo(CaseStatus.RESOLVED);
            assertThat(c.resolution()).isEqualTo(settled.resolution());
        });
    }
}
