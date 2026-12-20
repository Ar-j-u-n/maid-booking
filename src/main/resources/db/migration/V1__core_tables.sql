-- Core tables. Each aggregate is stored whole as a JSON document (the domain record), plus the columns
-- the repositories look things up by.

create table maids (
    id         text primary key,
    mobile     text,
    data       jsonb       not null,
    updated_at timestamptz not null default now()
);
create unique index maids_mobile_key on maids (mobile) where mobile is not null;

create table bookings (
    id          text primary key,
    maid_id     text        not null,
    customer_id text        not null,
    first_start timestamptz not null,
    last_end    timestamptz not null,
    created_at  timestamptz not null,
    data        jsonb       not null,
    updated_at  timestamptz not null default now()
);
create index bookings_maid_time on bookings (maid_id, first_start, last_end);
create index bookings_customer on bookings (customer_id);

create table payments (
    id            text primary key,
    booking_id    text        not null,
    occurrence_id text        not null,
    status        text        not null,
    created_at    timestamptz not null,
    data          jsonb       not null
);
create index payments_booking on payments (booking_id, created_at);
create index payments_occurrence on payments (occurrence_id, status);

-- Replays of requests sent with an Idempotency-Key. scope keeps bookings, payments and cancellations apart.
create table idempotency_keys (
    scope       text        not null,
    key         text        not null,
    fingerprint text        not null,
    result      jsonb,
    created_at  timestamptz not null default now(),
    primary key (scope, key)
);
