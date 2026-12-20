-- Where each professional was last on their way to a visit: one row per visit (occurrence), replaced as they move,
-- deleted once they arrive, start, finish, the visit is cancelled or handed on, and swept when stale. Never history.
create table visit_locations (
    occurrence_id text             primary key,
    booking_id    text             not null,
    maid_id       text             not null,
    lat           double precision not null,
    lng           double precision not null,
    accuracy_m    double precision,
    recorded_at   timestamptz      not null
);
create index visit_locations_booking on visit_locations (booking_id);
