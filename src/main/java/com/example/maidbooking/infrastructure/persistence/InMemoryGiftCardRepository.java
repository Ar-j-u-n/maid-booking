package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.GiftCardRepository;
import com.example.maidbooking.domain.relationship.GiftCard;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryGiftCardRepository implements GiftCardRepository {

    private final ConcurrentHashMap<String, GiftCard> cards = new ConcurrentHashMap<>();

    @Override
    public GiftCard save(GiftCard card) {
        cards.put(card.id(), card);
        return card;
    }

    @Override
    public Optional<GiftCard> findByCodeHash(String codeHash) {
        return cards.values().stream().filter(c -> c.codeHash().equals(codeHash)).findFirst();
    }

    @Override
    public List<GiftCard> findByBuyer(String buyerId) {
        return cards.values().stream().filter(c -> c.buyerId().equals(buyerId))
                .sorted(Comparator.comparing(GiftCard::purchasedAt).reversed()).toList();
    }

    @Override
    public List<GiftCard> findAll() {
        return cards.values().stream().sorted(Comparator.comparing(GiftCard::purchasedAt).reversed()).toList();
    }

    @Override
    public boolean markRedeemed(String id, String accountId, Instant at) {
        boolean[] done = {false};
        cards.computeIfPresent(id, (key, card) -> {
            if (card.redeemedBy() != null) {
                return card;
            }
            done[0] = true;
            return card.redeemed(accountId, at);
        });
        return done[0];
    }
}
