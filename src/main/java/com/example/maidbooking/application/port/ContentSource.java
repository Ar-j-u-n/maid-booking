package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.catalogue.Catalogue;
import java.util.Map;
import java.util.Optional;

/** The content the apps show, kept as data files rather than code: the catalogue and each app's words. */
public interface ContentSource {

    /** Every category and service, prices and pictures. */
    Catalogue catalogue();

    /**
     * An app's word list (key to text, in the file's order), e.g. for {@code customer}; empty when there is no
     * such app.
     */
    Optional<Map<String, Object>> copy(String app);
}
