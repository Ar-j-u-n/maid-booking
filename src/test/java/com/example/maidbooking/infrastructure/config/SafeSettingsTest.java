package com.example.maidbooking.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.port.AttestationVerifier;
import com.example.maidbooking.domain.integrity.IntegrityVerdict;
import com.example.maidbooking.infrastructure.persistence.InMemoryAuditLog;
import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** The server refuses to start with settings that are only safe on a developer's machine. */
class SafeSettingsTest {

    private static final String REAL_SECRET = "k3P9x2Qm7Vt4Lw8Zr1Ns6Hy0Bd5Fg2Jc";

    @Test
    void aRealServerStartsWithARealSecretAndNothingElse() {
        assertThatCode(() -> AuthConfig.checkSafe(false, REAL_SECRET, "", true)).doesNotThrowAnyException();
    }

    @Test
    void aMissingOrShortSecretStopsTheStartEverywhere() {
        assertThatThrownBy(() -> AuthConfig.checkSafe(false, "", "", true)).hasMessageContaining("AUTH_TOKEN_SECRET");
        assertThatThrownBy(() -> AuthConfig.checkSafe(true, "short", "", true)).hasMessageContaining("32");
    }

    @Test
    void devConveniencesAreRefusedOutsideTheDevProfile() {
        assertThatThrownBy(() -> AuthConfig.checkSafe(false, AuthConfig.DEV_SECRET, "", true))
                .hasMessageContaining("development secret");
        assertThatThrownBy(() -> AuthConfig.checkSafe(false, REAL_SECRET, "123456", true))
                .hasMessageContaining("fixed-code");
        assertThatThrownBy(() -> AuthConfig.checkSafe(false, REAL_SECRET, "", false))
                .hasMessageContaining("auth.enforce=false");
    }

    @Test
    void blockingOnDeviceIntegrityWithoutAVerifierStopsTheStart() {
        IntegrityConfig config = new IntegrityConfig();
        AuditTrail audit = new AuditTrail(new InMemoryAuditLog(), new MutableClock(Fixtures.NOW));
        ObjectProvider<AttestationVerifier> none = new StaticListableBeanFactory().getBeanProvider(
                AttestationVerifier.class);

        assertThatThrownBy(() -> config.integrityGuard(
                new IntegrityConfig.Settings(Map.of("wallet-top-up", "block")), none, audit))
                .hasMessageContaining("no attestation verifier");
        assertThatCode(() -> config.integrityGuard(
                new IntegrityConfig.Settings(Map.of("wallet-top-up", "record")), none, audit))
                .doesNotThrowAnyException();

        StaticListableBeanFactory withVerifier = new StaticListableBeanFactory();
        withVerifier.addBean("verifier", (AttestationVerifier) (token, action, client) -> IntegrityVerdict.pass());
        assertThatCode(() -> config.integrityGuard(new IntegrityConfig.Settings(Map.of("wallet-top-up", "block")),
                withVerifier.getBeanProvider(AttestationVerifier.class), audit)).doesNotThrowAnyException();
    }

    @Test
    void theDevProfileMayUseThem() {
        assertThatCode(() -> AuthConfig.checkSafe(true, AuthConfig.DEV_SECRET, "123456", false))
                .doesNotThrowAnyException();
    }
}
