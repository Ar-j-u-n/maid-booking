-- Business rule versions (prices, slots, refunds, commission). Insert-only: a version is never edited.
create table rule_sets (
    version        integer      primary key,
    effective_from timestamptz  not null,
    created_at     timestamptz  not null,
    created_by     text,
    data           jsonb        not null
);

-- Which version each booking was sold under (0: made before rule sets, read as version 1).
alter table bookings add column rule_version integer not null default 0;
