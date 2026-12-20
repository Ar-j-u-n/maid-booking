package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.catalogue.CatalogueVersion;
import java.util.List;
import java.util.Optional;

/** Catalogue versions. Insert-only: a published version is never changed. */
public interface CatalogueRepository {

    /** The newest version, if any has been saved. */
    Optional<CatalogueVersion> latest();

    /** Every version, newest first. */
    List<CatalogueVersion> findAll();

    /** Saves a new version; refused (false) if that version number already exists. */
    boolean insert(CatalogueVersion version);
}
