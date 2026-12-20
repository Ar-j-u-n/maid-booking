package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.OtpRepository;
import com.example.maidbooking.application.port.OtpSender;
import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.application.port.TokenCodec;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.AccountStatus;
import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.domain.account.OtpChallenge;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.account.Session;
import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.ForbiddenException;
import com.example.maidbooking.domain.shared.MobileNumbers;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.RateLimitedException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Sign-in by one-time code, for all three roles:
 * <ul>
 *   <li>Customers: any number; the account is created on first sign-in.</li>
 *   <li>Partners: any number. A number with a professional's profile signs in to it; any other number signs up,
 *   and applies from the partner app (see {@link PartnerOnboardingService}).</li>
 *   <li>Admins: only numbers that already have an admin account.</li>
 * </ul>
 * A verified code opens a {@link Session}, returned as a signed token. The session keeps what the app said about the
 * phone ({@link ClientInfo}), refreshed whenever its last use is written down. A professional's sign-in is also an
 * {@link IntegrityAction#PARTNER_SIGN_IN} for the {@link IntegrityGuard}.
 */
public final class AuthService {

    /** How codes and sessions behave. {@code fixedCode} (development only) replaces random codes. */
    public record Settings(Duration codeValidFor, Duration resendAfter, int maxCodesPerHour, Duration sessionValidFor,
                           String fixedCode) {
    }

    public record CodeSent(String challengeId, Instant expiresAt, Instant resendAt) {
    }

    public record SignedIn(String token, Instant expiresAt, Account account, boolean newAccount) {
    }

    private static final SecureRandom RANDOM = new SecureRandom();

    /** How often a session's last use is written down: at most once in this long, not on every request. */
    static final Duration SEEN_EVERY = Duration.ofMinutes(5);

    private final AccountRepository accounts;
    private final OtpRepository otps;
    private final SessionRepository sessions;
    private final MaidRepository maids;
    private final OtpSender sender;
    private final TokenCodec tokens;
    private final AuditTrail audit;
    private final IntegrityGuard integrity;
    private final Clock clock;
    private final Settings settings;

    public AuthService(AccountRepository accounts, OtpRepository otps, SessionRepository sessions, MaidRepository maids,
                       OtpSender sender, TokenCodec tokens, AuditTrail audit, IntegrityGuard integrity, Clock clock,
                       Settings settings) {
        this.accounts = accounts;
        this.otps = otps;
        this.sessions = sessions;
        this.maids = maids;
        this.sender = sender;
        this.tokens = tokens;
        this.audit = audit;
        this.integrity = integrity;
        this.clock = clock;
        this.settings = settings;
    }

    public CodeSent requestCode(Role role, String rawMobile) {
        if (role == null) {
            throw new ValidationException("role is required");
        }
        String mobile = MobileNumbers.normalize(rawMobile, "mobile");
        checkMaySignIn(role, mobile);
        Instant now = clock.instant();
        List<OtpChallenge> lastHour = otps.issuedSince(role, mobile, now.minus(Duration.ofHours(1)));
        if (!lastHour.isEmpty()) {
            Instant resendAt = lastHour.get(0).createdAt().plus(settings.resendAfter());
            if (now.isBefore(resendAt)) {
                throw new RateLimitedException("Wait a little before asking for another code",
                        Duration.between(now, resendAt));
            }
        }
        if (lastHour.size() >= settings.maxCodesPerHour()) {
            Instant oldest = lastHour.get(lastHour.size() - 1).createdAt();
            throw new RateLimitedException("Too many codes for this number: try again later",
                    Duration.between(now, oldest.plus(Duration.ofHours(1))));
        }
        String code = settings.fixedCode() != null && !settings.fixedCode().isBlank()
                ? settings.fixedCode() : String.format("%06d", RANDOM.nextInt(1_000_000));
        OtpChallenge challenge = otps.save(OtpChallenge.issue(role, mobile, code, now, settings.codeValidFor()));
        sender.send(role, mobile, code);
        return new CodeSent(challenge.id(), challenge.expiresAt(), now.plus(settings.resendAfter()));
    }

    /**
     * Trades a right code for a session on the phone {@code client} describes.
     *
     * @param attestation the app's attestation token for this sign-in, or null (see {@link IntegrityGuard})
     */
    public SignedIn verify(String challengeId, String code, ClientInfo client, String attestation) {
        OtpChallenge challenge = otps.findById(challengeId)
                .orElseThrow(() -> new NotFoundException("Sign-in code", challengeId));
        Instant now = clock.instant();
        OtpChallenge used;
        try {
            used = challenge.verify(code, now);
        } catch (ConflictException e) {
            if ("OTP_WRONG".equals(e.code())) {
                otps.save(challenge.failedAttempt());
            }
            throw e;
        }
        if (used.role() == Role.PARTNER) {
            // Before the code is used up: a refused professional can try again with the same code.
            integrity.check(IntegrityAction.PARTNER_SIGN_IN, null, client, attestation);
        }
        otps.save(used);
        checkMaySignIn(used.role(), used.mobile());
        var existing = accounts.findByRoleAndMobile(used.role(), used.mobile());
        Account account = existing.orElseGet(() -> accounts.save(register(used.role(), used.mobile(), now)));
        Session.Opened opened = Session.open(account, now, settings.sessionValidFor(), client);
        Session session = sessions.save(opened.session());
        String token = tokens.issue(new TokenCodec.Claims(opened.secret(), account.id(), account.role(),
                session.expiresAt()));
        Principal principal = new Principal(account.id(), account.role(), account.maidId(), session.id());
        audit.record(principal, existing.isEmpty() ? "ACCOUNT_CREATED" : "SIGNED_IN", "account", account.id(),
                Map.of("role", account.role().name()));
        return new SignedIn(token, session.expiresAt(), account, existing.isEmpty());
    }

    /**
     * The account behind a bearer token: 401 if the token is bad, the session ended or the account is inactive. At
     * most every {@link #SEEN_EVERY} it also writes down the session's last use and the phone {@code client} says it
     * is.
     */
    public Principal authenticate(String token, ClientInfo client) {
        Instant now = clock.instant();
        TokenCodec.Claims claims = tokens.read(token, now)
                .orElseThrow(() -> new UnauthorizedException("Sign in again", "TOKEN_INVALID"));
        Session session = sessions.findById(Session.idFor(claims.sessionSecret()))
                .filter(s -> s.isValidAt(now))
                .orElseThrow(() -> new UnauthorizedException("You were signed out: sign in again", "SESSION_ENDED"));
        Account account = accounts.findById(session.accountId())
                .filter(Account::isActive)
                .orElseThrow(() -> new UnauthorizedException("This account can't sign in", "ACCOUNT_INACTIVE"));
        if (session.lastSeenAt() == null || !now.isBefore(session.lastSeenAt().plus(SEEN_EVERY))) {
            sessions.markSeen(session.id(), now, client);
        }
        return new Principal(account.id(), account.role(), account.maidId(), session.id());
    }

    public void signOut(Principal principal) {
        sessions.findById(principal.sessionId()).ifPresent(s -> sessions.save(s.revoke(clock.instant())));
        audit.record(principal, "SIGNED_OUT", "account", principal.accountId());
    }

    /** Ends every session of an account (deletion, suspension). */
    public void signOutEverywhere(String accountId) {
        Instant now = clock.instant();
        sessions.findOpenByAccount(accountId).forEach(s -> sessions.save(s.revoke(now)));
    }

    /**
     * Forgets sessions that were revoked or have expired: their tokens are refused either way, so this only keeps the
     * table small. Run by {@code SessionSweeper}. Returns how many.
     */
    public int forgetEndedSessions() {
        return sessions.deleteEnded(clock.instant());
    }

    private void checkMaySignIn(Role role, String mobile) {
        var account = accounts.findByRoleAndMobile(role, mobile);
        if (account.isPresent() && account.get().status() == AccountStatus.SUSPENDED) {
            throw new ForbiddenException("This account is suspended: contact support", "ACCOUNT_SUSPENDED");
        }
        switch (role) {
            case CUSTOMER -> { }
            case PARTNER -> professionalWith(mobile)
                    .filter(maid -> maid.status() == PartnerStatus.SUSPENDED)
                    .ifPresent(maid -> {
                        throw new ForbiddenException("Your profile is suspended: contact support", "PARTNER_SUSPENDED");
                    });
            case ADMIN -> {
                if (account.isEmpty()) {
                    throw new NotFoundException("Admin account with mobile", mobile);
                }
            }
        }
    }

    private java.util.Optional<Maid> professionalWith(String mobile) {
        return maids.findAll().stream()
                .filter(maid -> maid.hasMobile(mobile))
                .filter(maid -> maid.status() != PartnerStatus.DELETED)
                .findFirst();
    }

    private Account register(Role role, String mobile, Instant now) {
        return switch (role) {
            case CUSTOMER -> Account.register(Role.CUSTOMER, mobile, null, now);
            case PARTNER -> Account.register(Role.PARTNER, mobile, professionalWith(mobile).map(Maid::id).orElse(null), now);
            case ADMIN -> throw new NotFoundException("Admin account with mobile", mobile);
        };
    }
}
