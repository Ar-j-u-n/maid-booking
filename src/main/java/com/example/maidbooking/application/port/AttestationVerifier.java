package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.integrity.IntegrityVerdict;

/**
 * Checks an attestation token an app sent ({@code X-Device-Attestation}) with the platform that issued it: Google
 * Play Integrity for Android, Apple App Attest for iOS. Only {@code NotConfiguredAttestationVerifier} exists today,
 * because both need a published, signed app (see the README, <i>Device integrity</i>, for how to add the real ones).
 *
 * <p>An implementation must check that the token is fresh and single-use, that it names our package or app id and
 * signing certificate, and that its request hash binds it to {@code action}; it must never log the token.
 */
public interface AttestationVerifier {

    /** The verdict on {@code token}, sent by {@code client} for {@code action}. Never null; never throws for a bad token. */
    IntegrityVerdict verify(String token, IntegrityAction action, ClientInfo client);
}
