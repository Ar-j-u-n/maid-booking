package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.location.WaitlistEntry;
import java.util.List;

/** People asking to hear when we arrive in their city. */
public interface WaitlistRepository {

    WaitlistEntry save(WaitlistEntry entry);

    /** Oldest first. */
    List<WaitlistEntry> findAll();
}
