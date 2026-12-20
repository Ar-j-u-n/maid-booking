-- Coupons, set up in the admin portal; switched off, never deleted. Redemptions are read from the bookings.
create table coupons (
    code       text        primary key,
    created_at timestamptz not null,
    data       jsonb       not null
);

-- Passes customers bought. Visits left are read from the bookings, never stored.
create table passes (
    id           text        primary key,
    customer_id  text        not null,
    purchased_at timestamptz not null,
    data         jsonb       not null
);
create index passes_customer on passes (customer_id, purchased_at);
