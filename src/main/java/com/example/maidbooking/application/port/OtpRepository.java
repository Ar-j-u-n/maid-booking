package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.account.OtpChallenge;
import com.example.maidbooking.domain.account.Role;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface OtpRepository {

    OtpChallenge save(OtpChallenge challenge);

    Optional<OtpChallenge> findById(String id);

    /** Codes sent to this number for this role since {@code since}, newest first. */
    List<OtpChallenge> issuedSince(Role role, String mobile, Instant since);
}
