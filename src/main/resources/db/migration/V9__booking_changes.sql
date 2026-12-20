-- What happens to a booking after it is made, kept beside it: the professional's way to the door (kind 'progress',
-- id = the occurrence), requests for more time ('extension'), moves to another time ('reschedule') and visits we
-- couldn't serve awaiting the customer's choice ('recovery'). `open` marks pending extensions and recoveries.
create table booking_changes (
    kind       text        not null,
    id         text        not null,
    booking_id text        not null,
    created_at timestamptz not null,
    open       boolean     not null default false,
    data       jsonb       not null,
    primary key (kind, id)
);
create index booking_changes_booking on booking_changes (booking_id, kind, created_at);
create index booking_changes_open on booking_changes (kind, created_at) where open;
