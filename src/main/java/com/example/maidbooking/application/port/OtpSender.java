package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.Role;

/** Delivers a sign-in code. The only implementation today logs it: there is no SMS provider yet. */
public interface OtpSender {

    void send(Role role, String mobile, String code);
}
