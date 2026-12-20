package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.CatalogueRepository;
import com.example.maidbooking.domain.catalogue.CatalogueVersion;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcCatalogueRepository implements CatalogueRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcCatalogueRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<CatalogueVersion> latest() {
        return jdbc.query("select data from catalogue_versions order by version desc limit 1",
                (rs, n) -> json.read(rs.getString(1), CatalogueVersion.class)).stream().findFirst();
    }

    @Override
    public List<CatalogueVersion> findAll() {
        return jdbc.query("select data from catalogue_versions order by version desc",
                (rs, n) -> json.read(rs.getString(1), CatalogueVersion.class));
    }

    @Override
    public boolean insert(CatalogueVersion version) {
        return jdbc.update("""
                insert into catalogue_versions (version, created_at, created_by, data)
                values (?, ?, ?, ?::jsonb) on conflict (version) do nothing
                """, version.version(), Timestamp.from(version.createdAt()), version.createdBy(),
                json.write(version)) == 1;
    }
}
