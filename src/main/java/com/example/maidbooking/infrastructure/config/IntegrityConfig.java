package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.IntegrityGuard;
import com.example.maidbooking.application.port.AttestationVerifier;
import com.example.maidbooking.domain.integrity.IntegrityPolicy;
import com.example.maidbooking.infrastructure.integrity.NotConfiguredAttestationVerifier;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Device integrity ({@code integrity.*}): how strictly each sensitive action checks that a real phone running our app
 * made the request ({@link IntegrityPolicy}), and who checks attestation tokens. Until an {@link AttestationVerifier}
 * bean for Play Integrity and App Attest is declared, the {@link NotConfiguredAttestationVerifier} is used, and the
 * server refuses to start with any action in {@code block} mode, which would refuse every request.
 */
@Configuration
@EnableConfigurationProperties(IntegrityConfig.Settings.class)
public class IntegrityConfig {

    private static final Logger log = LoggerFactory.getLogger(IntegrityConfig.class);

    /**
     * {@code integrity.actions}: an action's key ({@code partner-arrived}) to {@code "off"}, {@code "record"} or
     * {@code "block"}. Missing actions are off.
     */
    @ConfigurationProperties(prefix = "integrity")
    public record Settings(Map<String, String> actions) {

        IntegrityPolicy policy() {
            return IntegrityPolicy.parse(actions);
        }
    }

    @Bean
    IntegrityGuard integrityGuard(Settings settings, ObjectProvider<AttestationVerifier> verifiers, AuditTrail audit) {
        IntegrityPolicy policy = settings.policy();
        AttestationVerifier verifier = verifiers.getIfAvailable();
        if (verifier == null) {
            if (policy.blocksAnything()) {
                throw new IllegalStateException("integrity.actions has \"block\" but no attestation verifier is set"
                        + " up, so every such request would be refused: use \"record\" until Play Integrity and"
                        + " App Attest are (see the README, Device integrity)");
            }
            verifier = new NotConfiguredAttestationVerifier();
        }
        log.info("Device integrity: {} (verifier: {})", policy, verifier.getClass().getSimpleName());
        return new IntegrityGuard(policy, verifier, audit);
    }
}
