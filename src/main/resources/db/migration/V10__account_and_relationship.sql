-- Customers' ratings of visits: one per visit, never changed. The professional's rating is kept up to date from them.
create table visit_ratings (
    occurrence_id text        primary key,
    customer_id   text        not null,
    maid_id       text        not null,
    created_at    timestamptz not null,
    data          jsonb       not null
);
create index visit_ratings_customer on visit_ratings (customer_id, created_at);

-- Professionals' ratings of households: one per visit; only admins read them.
create table household_ratings (
    occurrence_id text        primary key,
    customer_id   text        not null,
    maid_id       text        not null,
    created_at    timestamptz not null,
    data          jsonb       not null
);
create index household_ratings_customer on household_ratings (customer_id, created_at);
create index household_ratings_maid on household_ratings (maid_id, created_at);

-- Customers' favourite professionals.
create table favourites (
    customer_id text        not null,
    maid_id     text        not null,
    added_at    timestamptz not null,
    primary key (customer_id, maid_id)
);

-- Gift cards. Looked up by the code's SHA-256 (code_hash); redeemed_by is set once, by a conditional update.
create table gift_cards (
    id           text        primary key,
    code_hash    text        not null unique,
    buyer_id     text        not null,
    purchased_at timestamptz not null,
    redeemed_by  text,
    redeemed_at  timestamptz,
    data         jsonb       not null
);
create index gift_cards_buyer on gift_cards (buyer_id, purchased_at);
