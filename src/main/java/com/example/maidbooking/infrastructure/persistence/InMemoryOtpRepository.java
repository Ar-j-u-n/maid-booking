package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.OtpRepository;
import com.example.maidbooking.domain.account.OtpChallenge;
import com.example.maidbooking.domain.account.Role;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryOtpRepository implements OtpRepository {

    private final Map<String, OtpChallenge> challenges = new ConcurrentHashMap<>();

    @Override
    public OtpChallenge save(OtpChallenge challenge) {
        challenges.put(challenge.id(), challenge);
        return challenge;
    }

    @Override
    public Optional<OtpChallenge> findById(String id) {
        return Optional.ofNullable(id == null ? null : challenges.get(id));
    }

    @Override
    public List<OtpChallenge> issuedSince(Role role, String mobile, Instant since) {
        return challenges.values().stream()
                .filter(c -> c.role() == role && c.mobile().equals(mobile) && !c.createdAt().isBefore(since))
                .sorted(Comparator.comparing(OtpChallenge::createdAt).reversed())
                .toList();
    }
}
