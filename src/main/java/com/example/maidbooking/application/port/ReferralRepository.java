package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.wallet.Referral;
import java.util.List;
import java.util.Optional;

/** Referral codes (one per account) and the friends who joined with them. */
public interface ReferralRepository {

    Optional<String> codeOf(String accountId);

    Optional<String> ownerOfCode(String code);

    /** False when the account already has a code or the code is taken. */
    boolean saveCode(String accountId, String code);

    Optional<Referral> findByReferee(String refereeId);

    List<Referral> findByReferrer(String referrerId);

    /** False when the friend was already referred. */
    boolean insert(Referral referral);

    void update(Referral referral);
}
