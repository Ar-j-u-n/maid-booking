-- Pan-India: customers' saved addresses, and people asking to hear when we arrive in their city.

create table addresses (
    id          text         primary key,
    account_id  text         not null,
    created_at  timestamptz  not null,
    data        jsonb        not null,
    updated_at  timestamptz  not null default now()
);
create index addresses_account on addresses (account_id, created_at);

create table waitlist (
    id          text         primary key,
    city_key    text         not null,
    created_at  timestamptz  not null,
    data        jsonb        not null
);
create index waitlist_city on waitlist (city_key);
