package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.application.HelpService;
import com.example.maidbooking.application.RuleBook;
import com.example.maidbooking.application.SupportPolicy;
import com.example.maidbooking.application.SupportService;
import com.example.maidbooking.application.WalletLedger;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PaymentGateway;
import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.application.port.SupportCaseRepository;
import com.example.maidbooking.infrastructure.persistence.InMemorySupportCaseRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcSupportCaseRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Reports about visits (complaints, damage claims, instant refunds) and the Help page. Rules under {@code support.*}. */
@Configuration
@EnableConfigurationProperties(SupportConfig.SupportProperties.class)
public class SupportConfig {

    /** See {@link SupportPolicy}; defaults in application.yml. */
    @ConfigurationProperties("support")
    public record SupportProperties(int reportHours, BigDecimal damageCoverRupees, int instantRefunds,
                                    int instantRefundDays, int refundDays, BigDecimal maxCreditsRupees) {

        SupportPolicy policy() {
            return new SupportPolicy(reportHours, damageCoverRupees, instantRefunds, instantRefundDays, refundDays,
                    maxCreditsRupees);
        }
    }

    @Bean
    public SupportPolicy supportPolicy(SupportProperties properties) {
        return properties.policy();
    }

    @Bean
    public SupportService supportService(BookingRepository bookings, PaymentRepository payments,
                                         PaymentGateway gateway, WalletLedger ledger, SupportCaseRepository cases,
                                         AccountRepository accounts, MaidRepository maids, CatalogueService catalogue,
                                         RuleBook rules, MaidLockManager locks, AuditTrail audit, Clock clock,
                                         @Value("${booking.market-zone:Asia/Kolkata}") String marketZone,
                                         SupportPolicy policy) {
        return new SupportService(bookings, payments, gateway, ledger, cases, accounts, maids, catalogue, rules, locks,
                audit, clock, ZoneId.of(marketZone), policy);
    }

    @Bean
    public HelpService helpService(SupportPolicy policy) {
        HelpService.HelpContent content = read("content/help.json");
        return new HelpService(() -> content, policy);
    }

    private static HelpService.HelpContent read(String path) {
        ObjectMapper mapper = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        try (InputStream in = SupportConfig.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + path);
            }
            return mapper.readValue(in, HelpService.HelpContent.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        SupportCaseRepository supportCaseRepository() {
            return new InMemorySupportCaseRepository();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        SupportCaseRepository supportCaseRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcSupportCaseRepository(jdbc, json);
        }
    }
}
