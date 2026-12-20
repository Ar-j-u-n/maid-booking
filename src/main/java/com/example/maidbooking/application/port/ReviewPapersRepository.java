package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.partner.ReviewPapers;
import java.util.Optional;

/** A professional's ID photo details and references, one record per professional. */
public interface ReviewPapersRepository {

    Optional<ReviewPapers> findByMaid(String maidId);

    /** Adds or replaces the professional's papers. */
    ReviewPapers save(ReviewPapers papers);
}
