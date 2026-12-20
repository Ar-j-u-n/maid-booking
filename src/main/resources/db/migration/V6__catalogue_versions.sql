-- Catalogue versions (services, lengths, prices, pictures, city price factors), edited in the admin portal.
-- Insert-only: a version is never edited. Version 1 is saved from content/catalogue.json on first use.
create table catalogue_versions (
    version    integer     primary key,
    created_at timestamptz not null,
    created_by text,
    data       jsonb       not null
);
