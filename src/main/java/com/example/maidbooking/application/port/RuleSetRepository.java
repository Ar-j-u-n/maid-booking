package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.rules.RuleSet;
import java.util.List;
import java.util.Optional;

/** Rule set versions. Insert-only: a published version is never changed. */
public interface RuleSetRepository {

    /** Every version, oldest first. */
    List<RuleSet> findAll();

    Optional<RuleSet> findByVersion(int version);

    /** Saves a new version; refused (false) if that version number already exists. */
    boolean insert(RuleSet rules);
}
