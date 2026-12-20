package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.AccountService;
import com.example.maidbooking.application.DeletionGuard;
import org.springframework.beans.factory.ObjectProvider;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.AuthService;
import com.example.maidbooking.application.IntegrityGuard;
import com.example.maidbooking.application.SignedInDevices;
import com.example.maidbooking.application.PayoutService;
import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.application.port.AuditLog;
import com.example.maidbooking.application.port.BookingRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.OtpRepository;
import com.example.maidbooking.application.port.OtpSender;
import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.application.port.TokenCodec;
import com.example.maidbooking.infrastructure.auth.HmacTokenCodec;
import com.example.maidbooking.infrastructure.auth.LoggingOtpSender;
import com.example.maidbooking.infrastructure.auth.SessionSweeper;
import java.time.Clock;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Sign-in, accounts and the audit log. Settings live under {@code auth.*} in application.yml. */
@Configuration
public class AuthConfig {

    static final String DEV_SECRET = "dev-only-secret-change-me-in-production-0123456789";
    static final String DEV_PROFILE = "dev";
    private static final int MIN_SECRET_LENGTH = 32;

    private static final Logger log = LoggerFactory.getLogger(AuthConfig.class);

    @Bean
    TokenCodec tokenCodec(@Value("${auth.token-secret:}") String secret,
                          @Value("${auth.fixed-code:}") String fixedCode,
                          @Value("${auth.enforce:true}") boolean enforce,
                          Environment environment) {
        checkSafe(environment.acceptsProfiles(Profiles.of(DEV_PROFILE)), secret, fixedCode, enforce);
        if (DEV_SECRET.equals(secret)) {
            log.warn("auth.token-secret is the development default (dev profile)");
        }
        return new HmacTokenCodec(secret);
    }

    /**
     * Fails the start rather than run unsafely: no secret, a short one, or one of the dev conveniences (the
     * well-known secret, one sign-in code for everybody, sign-in not enforced) outside the dev profile.
     */
    static void checkSafe(boolean dev, String secret, String fixedCode, boolean enforce) {
        if (secret == null || secret.length() < MIN_SECRET_LENGTH) {
            throw new IllegalStateException("Set AUTH_TOKEN_SECRET to 32 or more random characters"
                    + " (or run with --spring.profiles.active=dev on a developer machine)");
        }
        if (dev) {
            return;
        }
        if (DEV_SECRET.equals(secret)) {
            throw new IllegalStateException("auth.token-secret is the public development secret: set AUTH_TOKEN_SECRET");
        }
        if (fixedCode != null && !fixedCode.isBlank()) {
            throw new IllegalStateException("auth.fixed-code lets anyone sign in as anyone: only the dev profile may set it");
        }
        if (!enforce) {
            throw new IllegalStateException("auth.enforce=false opens customer data to anyone: only the dev profile may set it");
        }
    }

    @Bean
    OtpSender otpSender() {
        return new LoggingOtpSender();
    }

    @Bean
    AuditTrail auditTrail(AuditLog log, Clock clock) {
        return new AuditTrail(log, clock);
    }

    @Bean
    AuthService authService(AccountRepository accounts, OtpRepository otps, SessionRepository sessions,
                            MaidRepository maids, OtpSender sender, TokenCodec tokens, AuditTrail audit,
                            IntegrityGuard integrity, Clock clock,
                            @Value("${auth.code-valid-minutes:5}") long codeMinutes,
                            @Value("${auth.resend-after-seconds:30}") long resendSeconds,
                            @Value("${auth.max-codes-per-hour:5}") int maxPerHour,
                            @Value("${auth.session-valid-days:30}") long sessionDays,
                            @Value("${auth.fixed-code:}") String fixedCode) {
        if (!fixedCode.isBlank()) {
            log.warn("auth.fixed-code is set: every sign-in code is the same (dev profile)");
        }
        return new AuthService(accounts, otps, sessions, maids, sender, tokens, audit, integrity, clock,
                new AuthService.Settings(Duration.ofMinutes(codeMinutes), Duration.ofSeconds(resendSeconds),
                        maxPerHour, Duration.ofDays(sessionDays), fixedCode));
    }

    @Bean
    SignedInDevices signedInDevices(AccountRepository accounts, SessionRepository sessions, AuditTrail audit,
                                    Clock clock) {
        return new SignedInDevices(accounts, sessions, audit, clock);
    }

    /** Forgets revoked and expired sessions; {@code auth.session-sweep-minutes: 0} stops it. */
    @Bean
    @ConditionalOnExpression("${auth.session-sweep-minutes:60} > 0")
    SessionSweeper sessionSweeper(AuthService auth, @Value("${auth.session-sweep-minutes:60}") long minutes) {
        return new SessionSweeper(auth, minutes);
    }

    @Bean
    AccountService accountService(AccountRepository accounts, BookingRepository bookings, MaidRepository maids,
                                  MaidLockManager locks, AuthService auth, AuditTrail audit, Clock clock,
                                  PayoutService payouts, AddressRepository addresses,
                                  ObjectProvider<DeletionGuard> guards) {
        return new AccountService(accounts, bookings, maids, locks, auth, audit, clock, payouts, addresses,
                guards.orderedStream().toList());
    }
}
