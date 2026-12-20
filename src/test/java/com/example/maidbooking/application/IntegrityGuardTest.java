package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.port.AttestationVerifier;
import com.example.maidbooking.domain.account.AuditEntry;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.integrity.IntegrityPolicy;
import com.example.maidbooking.domain.integrity.IntegrityVerdict;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The three modes: off does nothing, record writes the verdict down, block also refuses anything but a pass. */
class IntegrityGuardTest {

    private static final ClientInfo PHONE = ClientInfo.of("partner", "1.0", "1", "android", "15", "Pixel 8",
            "en-IN", "Asia/Kolkata", "0b5c3b1e-7a52-4c8e-9f0a-2d6e8c4b1a37");
    private static final Principal PRO = new Principal("acc-pro", Role.PARTNER, "pro-1", "session-1");

    private final InMemoryAuditLog log = new InMemoryAuditLog();
    private final List<String> checkedTokens = new ArrayList<>();
    /** Passes the token "genuine", fails any other. */
    private final AttestationVerifier verifier = (token, action, client) -> {
        checkedTokens.add(token);
        return "genuine".equals(token) ? IntegrityVerdict.pass() : IntegrityVerdict.fail("emulator");
    };

    private IntegrityGuard guard(String mode) {
        return new IntegrityGuard(IntegrityPolicy.parse(Map.of("partner-arrived", mode)), verifier,
                new AuditTrail(log, new MutableClock(Fixtures.NOW)));
    }

    private List<AuditEntry> checks() {
        return log.recent(50, null, null).stream().filter(e -> e.action().equals("DEVICE_CHECKED")).toList();
    }

    @Test
    void offChecksNothingAndWritesNothing() {
        guard("off").check(IntegrityAction.PARTNER_ARRIVED, PRO, PHONE, "forged");

        assertThat(checkedTokens).isEmpty();
        assertThat(checks()).isEmpty();
    }

    @Test
    void recordWritesTheVerdictAndLetsTheRequestThrough() {
        IntegrityGuard guard = guard("record");
        guard.check(IntegrityAction.PARTNER_ARRIVED, PRO, PHONE, "forged");
        guard.check(IntegrityAction.PARTNER_ARRIVED, PRO, PHONE, null);
        guard.check(IntegrityAction.PARTNER_START, PRO, PHONE, "forged"); // off: not named

        assertThat(checks()).extracting(e -> e.detail().get("outcome")).containsExactlyInAnyOrder("FAILED", "MISSING");
        assertThat(checks()).allSatisfy(e -> {
            assertThat(e.actorId()).isEqualTo("acc-pro");
            assertThat(e.targetId()).isEqualTo(PHONE.installId());
            assertThat(e.detail()).containsEntry("refused", "false").doesNotContainValue("forged");
        });
        assertThat(checkedTokens).containsExactly("forged"); // a missing token isn't sent to the verifier
    }

    @Test
    void blockRefusesAnythingButAPass() {
        IntegrityGuard guard = guard("block");

        guard.check(IntegrityAction.PARTNER_ARRIVED, PRO, PHONE, "genuine");
        for (String token : new String[] {"forged", null, "  "}) {
            assertThatThrownBy(() -> guard.check(IntegrityAction.PARTNER_ARRIVED, PRO, PHONE, token))
                    .isInstanceOfSatisfying(ForbiddenException.class,
                            e -> assertThat(e.code()).isEqualTo("DEVICE_CHECK_FAILED"));
        }
        assertThat(checks()).extracting(e -> e.detail().get("refused")).containsExactlyInAnyOrder("false", "true",
                "true", "true");
    }

    @Test
    void aVerdictFromAnotherSignalIsJudgedTheSameWay() {
        // How a mock-location report would use it: its own verdict, the same modes.
        assertThatThrownBy(() -> guard("block").judge(IntegrityAction.PARTNER_ARRIVED, PRO, ClientInfo.UNKNOWN,
                IntegrityVerdict.fail("mock location")))
                .isInstanceOf(ForbiddenException.class);
        assertThat(checks()).singleElement().satisfies(e -> assertThat(e.detail())
                .containsEntry("reason", "mock location").containsEntry("outcome", "FAILED"));
    }
}
