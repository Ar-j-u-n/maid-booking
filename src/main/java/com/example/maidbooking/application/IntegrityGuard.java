package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AttestationVerifier;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.integrity.IntegrityMode;
import com.example.maidbooking.domain.integrity.IntegrityPolicy;
import com.example.maidbooking.domain.integrity.IntegrityVerdict;
import com.example.maidbooking.domain.shared.ForbiddenException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies the {@link IntegrityPolicy} to one request: whether the phone behind it is a real one running our app.
 * <ul>
 *   <li>{@code off}: nothing happens (the default for every action).</li>
 *   <li>{@code record}: the verdict is logged and written to the audit trail ({@code DEVICE_CHECKED}); the request
 *       goes ahead.</li>
 *   <li>{@code block}: as {@code record}, and anything but a passing verdict is refused with 403
 *       {@code DEVICE_CHECK_FAILED}.</li>
 * </ul>
 * Handlers ask for it with {@code @Integrity} ({@code IntegrityInterceptor}); sign-in, whose action depends on the
 * role in the code, calls {@link #check} itself. The attestation token is never logged or stored.
 */
public final class IntegrityGuard {

    private static final Logger log = LoggerFactory.getLogger(IntegrityGuard.class);

    private final IntegrityPolicy policy;
    private final AttestationVerifier verifier;
    private final AuditTrail audit;

    public IntegrityGuard(IntegrityPolicy policy, AttestationVerifier verifier, AuditTrail audit) {
        this.policy = policy;
        this.verifier = verifier;
        this.audit = audit;
    }

    /**
     * Checks the attestation {@code token} the app sent for {@code action} (null or blank: it sent none) and acts on
     * the verdict as {@link #judge} does.
     *
     * @param actor who is signed in, or null (signing in)
     */
    public void check(IntegrityAction action, Principal actor, ClientInfo client, String token) {
        if (policy.modeFor(action) == IntegrityMode.OFF) {
            return;
        }
        IntegrityVerdict verdict = token == null || token.isBlank() ? IntegrityVerdict.missing()
                : verifier.verify(token, action, client);
        judge(action, actor, client, verdict);
    }

    /**
     * Acts on a verdict, however it was reached: from an attestation token ({@link #check}) or from another signal
     * about the phone, such as a location the platform marked as mock. Logs and audits it unless the action is off,
     * and in {@code block} mode refuses anything but a pass.
     */
    public void judge(IntegrityAction action, Principal actor, ClientInfo client, IntegrityVerdict verdict) {
        IntegrityMode mode = policy.modeFor(action);
        if (mode == IntegrityMode.OFF) {
            return;
        }
        boolean refused = mode == IntegrityMode.BLOCK && !verdict.isPass();
        log.info("Device check {} ({}): {} {}{}", action.key(), mode.key(), verdict.outcome(), verdict.reason(),
                refused ? ", refused" : "");
        audit.record(actor, "DEVICE_CHECKED", "install", client.installId(), Map.of(
                "action", action.key(), "mode", mode.key(), "outcome", verdict.outcome().name(),
                "reason", verdict.reason(), "refused", String.valueOf(refused)));
        if (refused) {
            throw new ForbiddenException("This phone couldn't be checked. Install the app from the store and try"
                    + " again.", "DEVICE_CHECK_FAILED");
        }
    }
}
