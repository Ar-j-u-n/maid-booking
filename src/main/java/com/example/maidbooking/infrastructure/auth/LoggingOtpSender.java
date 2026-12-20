package com.example.maidbooking.infrastructure.auth;

import com.example.maidbooking.application.port.OtpSender;
import com.example.maidbooking.domain.account.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Stand-in for an SMS provider: writes the code to the server log, with the number masked. */
public final class LoggingOtpSender implements OtpSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingOtpSender.class);

    @Override
    public void send(Role role, String mobile, String code) {
        log.info("Sign-in code for {} ******{}: {}", role.name().toLowerCase(), mobile.substring(6), code);
    }
}
