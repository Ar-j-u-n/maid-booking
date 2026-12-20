package com.example.maidbooking.domain.account;

import static com.example.maidbooking.support.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.InvalidStateTransitionException;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.Fixtures;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AccountRulesTest {

    @Test
    void codesAllowFiveTriesExpireAndWorkOnce() {
        OtpChallenge challenge = OtpChallenge.issue(Role.CUSTOMER, "98450 12345", "482913", NOW, Duration.ofMinutes(5));
        assertThat(challenge.codeHash()).doesNotContain("482913");
        assertThat(challenge.mobile()).isEqualTo("9845012345");

        OtpChallenge tried = challenge;
        for (int i = 0; i < OtpChallenge.MAX_ATTEMPTS; i++) {
            OtpChallenge current = tried;
            assertThatThrownBy(() -> current.verify("000000", NOW))
                    .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("OTP_WRONG"));
            tried = tried.failedAttempt();
        }
        OtpChallenge exhausted = tried;
        assertThatThrownBy(() -> exhausted.verify("482913", NOW))
                .isInstanceOfSatisfying(ConflictException.class,
                        e -> assertThat(e.code()).isEqualTo("OTP_TOO_MANY_ATTEMPTS"));

        assertThatThrownBy(() -> challenge.verify("482913", NOW.plus(Duration.ofMinutes(5))))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("OTP_EXPIRED"));
        OtpChallenge used = challenge.verify(" 482913 ", NOW.plusSeconds(10));
        assertThat(used.usedAt()).isEqualTo(NOW.plusSeconds(10));
        assertThatThrownBy(() -> used.verify("482913", NOW.plusSeconds(20)))
                .isInstanceOfSatisfying(ConflictException.class, e -> assertThat(e.code()).isEqualTo("OTP_USED"));
    }

    @Test
    void deletingAnAccountRemovesPersonalData() {
        Account account = Account.register(Role.CUSTOMER, "9845012345", null, NOW)
                .withProfile("Priya Sharma", "priya@example.com", NOW);
        Account deleted = account.delete(NOW.plusSeconds(60));
        assertThat(deleted.status()).isEqualTo(AccountStatus.DELETED);
        assertThat(deleted.mobile()).isNull();
        assertThat(deleted.name()).isNull();
        assertThat(deleted.email()).isNull();
        assertThat(deleted.id()).isEqualTo(account.id());
        assertThat(deleted.deletedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThatThrownBy(() -> deleted.withProfile("Priya", null, NOW))
                .isInstanceOf(InvalidStateTransitionException.class);
    }

    @Test
    void profileAndRoleRules() {
        assertThatThrownBy(() -> Account.register(Role.CUSTOMER, "12345", null, NOW))
                .isInstanceOf(ValidationException.class);
        Account applicant = Account.register(Role.PARTNER, "9845012345", null, NOW);
        assertThat(applicant.maidId()).isNull();
        assertThat(applicant.withMaid("pro-new", NOW).maidId()).isEqualTo("pro-new");
        assertThatThrownBy(() -> Account.register(Role.CUSTOMER, "9845012345", null, NOW).withMaid("pro-new", NOW))
                .isInstanceOf(ValidationException.class);
        Account account = Account.register(Role.CUSTOMER, "9845012345", "pro-asha", NOW);
        assertThat(account.maidId()).isNull();
        assertThatThrownBy(() -> account.withProfile("R2D2", null, NOW)).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> account.withProfile(null, "not-an-email", NOW)).isInstanceOf(ValidationException.class);
    }

    @Test
    void sessionsEndWhenRevokedOrExpired() {
        Account account = Account.register(Role.ADMIN, "9000000099", null, NOW);
        Session session = Session.open(account, NOW, Duration.ofDays(30), ClientInfo.UNKNOWN).session();
        assertThat(session.isValidAt(NOW.plus(Duration.ofDays(29)))).isTrue();
        assertThat(session.isValidAt(NOW.plus(Duration.ofDays(30)))).isFalse();
        assertThat(session.revoke(NOW.plusSeconds(1)).isValidAt(NOW.plusSeconds(2))).isFalse();
    }

    @Test
    void onlyApprovedProfessionalsAreListedAndDeletionRemovesHerDetails() {
        Maid maid = Fixtures.maid().build();
        assertThat(maid.status()).isEqualTo(PartnerStatus.APPROVED);
        assertThat(maid.isListed()).isTrue();
        assertThat(maid.withStatus(PartnerStatus.SUSPENDED).isListed()).isFalse();
        assertThat(maid.withStatus(PartnerStatus.APPLIED).isListed()).isFalse();

        Maid retired = maid.retire();
        assertThat(retired.status()).isEqualTo(PartnerStatus.DELETED);
        assertThat(retired.name()).isEqualTo("Former professional");
        assertThat(retired.profile().mobile()).isNull();
        assertThat(retired.id()).isEqualTo(maid.id());
        assertThatThrownBy(() -> retired.withStatus(PartnerStatus.APPROVED))
                .isInstanceOf(InvalidStateTransitionException.class);
    }
}
