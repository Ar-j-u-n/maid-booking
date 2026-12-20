-- Admin roles: one per admin account. Admins named in auth.admin-mobiles are owners even without a row.
create table admin_members (
    account_id text        primary key,
    role       text        not null,
    set_by     text,
    set_at     timestamptz not null
);

-- What a professional sends for review besides the application: their ID photo's details (the file itself is in
-- the document folder, under a random name) and up to two references.
create table review_papers (
    maid_id text  primary key,
    data    jsonb not null
);

-- Where each professional's payouts go (simulated).
create table payout_accounts (
    maid_id    text        primary key,
    upi_id     text        not null,
    updated_at timestamptz not null
);
