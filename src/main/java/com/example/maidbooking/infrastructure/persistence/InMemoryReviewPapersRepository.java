package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.ReviewPapersRepository;
import com.example.maidbooking.domain.partner.ReviewPapers;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryReviewPapersRepository implements ReviewPapersRepository {

    private final Map<String, ReviewPapers> byMaid = new ConcurrentHashMap<>();

    @Override
    public Optional<ReviewPapers> findByMaid(String maidId) {
        return Optional.ofNullable(byMaid.get(maidId));
    }

    @Override
    public ReviewPapers save(ReviewPapers papers) {
        byMaid.put(papers.maidId(), papers);
        return papers;
    }
}
