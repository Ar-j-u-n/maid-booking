package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.RatingRepository;
import com.example.maidbooking.domain.relationship.HouseholdRating;
import com.example.maidbooking.domain.relationship.VisitRating;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcRatingRepository implements RatingRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcRatingRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public boolean addVisitRating(VisitRating rating) {
        return jdbc.update("""
                insert into visit_ratings (occurrence_id, customer_id, maid_id, created_at, data)
                values (?, ?, ?, ?, ?::jsonb) on conflict (occurrence_id) do nothing
                """, rating.occurrenceId(), rating.customerId(), rating.maidId(), Timestamp.from(rating.createdAt()),
                json.write(rating)) == 1;
    }

    @Override
    public Optional<VisitRating> visitRating(String occurrenceId) {
        return jdbc.query("select data from visit_ratings where occurrence_id = ?",
                (rs, n) -> json.read(rs.getString(1), VisitRating.class), occurrenceId).stream().findFirst();
    }

    @Override
    public List<VisitRating> visitRatingsByCustomer(String customerId) {
        return jdbc.query("select data from visit_ratings where customer_id = ? order by created_at desc",
                (rs, n) -> json.read(rs.getString(1), VisitRating.class), customerId);
    }

    @Override
    public boolean addHouseholdRating(HouseholdRating rating) {
        return jdbc.update("""
                insert into household_ratings (occurrence_id, customer_id, maid_id, created_at, data)
                values (?, ?, ?, ?, ?::jsonb) on conflict (occurrence_id) do nothing
                """, rating.occurrenceId(), rating.customerId(), rating.maidId(), Timestamp.from(rating.createdAt()),
                json.write(rating)) == 1;
    }

    @Override
    public List<HouseholdRating> householdRatingsByMaid(String maidId) {
        return jdbc.query("select data from household_ratings where maid_id = ? order by created_at desc",
                (rs, n) -> json.read(rs.getString(1), HouseholdRating.class), maidId);
    }

    @Override
    public List<HouseholdRating> householdRatingsOf(String customerId) {
        return jdbc.query("select data from household_ratings where customer_id = ? order by created_at desc",
                (rs, n) -> json.read(rs.getString(1), HouseholdRating.class), customerId);
    }
}
