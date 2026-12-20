package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AccountService;
import com.example.maidbooking.application.AdminTeamService;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.AuthService;
import com.example.maidbooking.application.LiveUpdates;
import com.example.maidbooking.application.PartnerReviewService;
import com.example.maidbooking.application.PartnerService;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AdminMemberRepository;
import com.example.maidbooking.application.port.DocumentStore;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PayoutAccountRepository;
import com.example.maidbooking.application.port.ReviewPapersRepository;
import com.example.maidbooking.infrastructure.documents.FileSystemDocumentStore;
import com.example.maidbooking.infrastructure.persistence.InMemoryAdminMemberRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryPayoutAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryReviewPapersRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcAdminMemberRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcPayoutAccountRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.JdbcReviewPapersRepository;
import com.example.maidbooking.infrastructure.persistence.jdbc.StorageJson;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Admin roles, professionals' review papers (ID photo and references) and payout UPI IDs: their storage (by
 * {@code storage.kind}, as in {@link StorageConfig}) and services.
 *
 * <p>ID photos are files in {@code partner.documents-dir} (default: a folder in the system temp directory, fine for
 * a demo). On a real server, set it to a private folder outside the web root that is backed up.
 */
@Configuration
public class PartnerAndAdminConfig {

    @Bean
    AdminTeamService adminTeamService(AccountRepository accounts, AdminMemberRepository members, AuthService auth,
                                      AuditTrail audit, Clock clock,
                                      @Value("${auth.admin-mobiles:}") List<String> configuredOwners) {
        return new AdminTeamService(accounts, members, auth, audit, clock, new HashSet<>(configuredOwners));
    }

    /** An admin can delete their own account unless they are the last owner. */
    @Bean
    org.springframework.beans.factory.SmartInitializingSingleton lastOwnerRule(AccountService accountService,
                                                                                AdminTeamService team) {
        return () -> accountService.withLastAdminRule(team::isLastOwner);
    }

    @Bean
    PartnerReviewService partnerReviewService(AccountRepository accounts, MaidRepository maids,
                                              ReviewPapersRepository papers, PayoutAccountRepository payoutAccounts,
                                              DocumentStore documents, PartnerService partners, LiveUpdates live,
                                              AuditTrail audit, Clock clock) {
        return new PartnerReviewService(accounts, maids, papers, payoutAccounts, documents, partners, live, audit,
                clock);
    }

    @Bean
    DocumentStore documentStore(@Value("${partner.documents-dir:${java.io.tmpdir}/maid-booking-documents}")
                                String folder) {
        return new FileSystemDocumentStore(Path.of(folder));
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "memory", matchIfMissing = true)
    static class Memory {

        @Bean
        AdminMemberRepository adminMemberRepository() {
            return new InMemoryAdminMemberRepository();
        }

        @Bean
        ReviewPapersRepository reviewPapersRepository() {
            return new InMemoryReviewPapersRepository();
        }

        @Bean
        PayoutAccountRepository payoutAccountRepository() {
            return new InMemoryPayoutAccountRepository();
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "storage.kind", havingValue = "postgres")
    static class Postgres {

        @Bean
        AdminMemberRepository adminMemberRepository(JdbcTemplate jdbc) {
            return new JdbcAdminMemberRepository(jdbc);
        }

        @Bean
        ReviewPapersRepository reviewPapersRepository(JdbcTemplate jdbc, StorageJson json) {
            return new JdbcReviewPapersRepository(jdbc, json);
        }

        @Bean
        PayoutAccountRepository payoutAccountRepository(JdbcTemplate jdbc) {
            return new JdbcPayoutAccountRepository(jdbc);
        }
    }
}
