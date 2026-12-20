package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.relationship.GiftCard;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Gift cards bought. Only {@link #markRedeemed} changes one, and only once. */
public interface GiftCardRepository {

    GiftCard save(GiftCard card);

    Optional<GiftCard> findByCodeHash(String codeHash);

    /** The cards a customer bought, newest first. */
    List<GiftCard> findByBuyer(String buyerId);

    /** Every card, newest first. */
    List<GiftCard> findAll();

    /** Records who used it, if nobody has yet; false if someone had (so two can never both use it). */
    boolean markRedeemed(String id, String accountId, Instant at);
}
