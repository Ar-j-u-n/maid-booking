package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.ReviewPapersRepository;
import com.example.maidbooking.domain.partner.ReviewPapers;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcReviewPapersRepository implements ReviewPapersRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcReviewPapersRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<ReviewPapers> findByMaid(String maidId) {
        return jdbc.query("select data from review_papers where maid_id = ?",
                (rs, n) -> json.read(rs.getString(1), ReviewPapers.class), maidId).stream().findFirst();
    }

    @Override
    public ReviewPapers save(ReviewPapers papers) {
        jdbc.update("""
                insert into review_papers (maid_id, data) values (?, ?::jsonb)
                on conflict (maid_id) do update set data = excluded.data
                """, papers.maidId(), json.write(papers));
        return papers;
    }
}
