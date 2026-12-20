package com.example.maidbooking.infrastructure.integrity;

import com.example.maidbooking.application.port.AttestationVerifier;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.integrity.IntegrityVerdict;

/**
 * The verifier until Play Integrity and App Attest are set up: it can't check anything, and says so. With it, an
 * action in {@code record} mode logs {@code NOT_CONFIGURED}, and the server refuses to start with any action in
 * {@code block} mode (it would refuse every request).
 */
public final class NotConfiguredAttestationVerifier implements AttestationVerifier {

    @Override
    public IntegrityVerdict verify(String token, IntegrityAction action, ClientInfo client) {
        return IntegrityVerdict.notConfigured();
    }
}
