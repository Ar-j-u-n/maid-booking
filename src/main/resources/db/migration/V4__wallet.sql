-- The in-app balance: an append-only ledger. The balance is the sum of an account's entries.
create table ledger_entries (
    id          text         primary key,
    account_id  text         not null,
    reference   text         not null,
    created_at  timestamptz  not null,
    data        jsonb        not null,
    -- One entry per event: a repeated top-up, payment or refund is refused here.
    unique (account_id, reference)
);
create index ledger_entries_account on ledger_entries (account_id, created_at);

-- One referral code per account, made when it is first shown.
create table referral_codes (
    account_id  text  primary key,
    code        text  not null unique
);

-- A friend who joined with a code; at most one per friend.
create table referrals (
    referee_id   text         primary key,
    referrer_id  text         not null,
    claimed_at   timestamptz  not null,
    data         jsonb        not null
);
create index referrals_referrer on referrals (referrer_id);
