package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.partner.PayoutAccount;
import java.util.Optional;

/** Where each professional's payouts go. */
public interface PayoutAccountRepository {

    Optional<PayoutAccount> findByMaid(String maidId);

    /** Adds or replaces the professional's payout account. */
    PayoutAccount save(PayoutAccount account);
}
