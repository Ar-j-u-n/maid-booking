package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.GiftCardRepository;
import com.example.maidbooking.domain.relationship.GiftCard;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

/** The card as JSON; who redeemed it in columns of their own, so using it is one conditional update. */
public final class JdbcGiftCardRepository implements GiftCardRepository {

    private static final String COLUMNS = "select data, redeemed_by, redeemed_at from gift_cards ";

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcGiftCardRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private GiftCard read(ResultSet rs, int row) throws SQLException {
        GiftCard card = json.read(rs.getString(1), GiftCard.class);
        String by = rs.getString(2);
        Timestamp at = rs.getTimestamp(3);
        return by == null ? card : card.redeemed(by, at.toInstant());
    }

    @Override
    public GiftCard save(GiftCard card) {
        jdbc.update("""
                insert into gift_cards (id, code_hash, buyer_id, purchased_at, redeemed_by, redeemed_at, data)
                values (?, ?, ?, ?, ?, ?, ?::jsonb) on conflict (id) do nothing
                """, card.id(), card.codeHash(), card.buyerId(), Timestamp.from(card.purchasedAt()),
                card.redeemedBy(), card.redeemedAt() == null ? null : Timestamp.from(card.redeemedAt()),
                json.write(card));
        return card;
    }

    @Override
    public Optional<GiftCard> findByCodeHash(String codeHash) {
        return jdbc.query(COLUMNS + "where code_hash = ?", this::read, codeHash).stream().findFirst();
    }

    @Override
    public List<GiftCard> findByBuyer(String buyerId) {
        return jdbc.query(COLUMNS + "where buyer_id = ? order by purchased_at desc", this::read, buyerId);
    }

    @Override
    public List<GiftCard> findAll() {
        return jdbc.query(COLUMNS + "order by purchased_at desc", this::read);
    }

    @Override
    public boolean markRedeemed(String id, String accountId, Instant at) {
        return jdbc.update("update gift_cards set redeemed_by = ?, redeemed_at = ? where id = ? and redeemed_by is null",
                accountId, Timestamp.from(at), id) == 1;
    }
}
