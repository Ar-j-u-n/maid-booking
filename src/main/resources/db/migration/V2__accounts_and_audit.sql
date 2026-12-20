-- Accounts (customers, partners, admins), sign-in codes, sessions, and the audit log.

create table accounts (
    id         text primary key,
    role       text        not null,
    mobile     text,
    maid_id    text,
    status     text        not null,
    created_at timestamptz not null,
    data       jsonb       not null,
    updated_at timestamptz not null default now()
);
-- One live account per number and role; a deleted account has no number.
create unique index accounts_role_mobile_key on accounts (role, mobile) where status <> 'DELETED';
create index accounts_maid on accounts (maid_id);

create table otp_challenges (
    id         text primary key,
    role       text        not null,
    mobile     text        not null,
    created_at timestamptz not null,
    data       jsonb       not null
);
create index otp_challenges_lookup on otp_challenges (role, mobile, created_at);

create table sessions (
    id         text primary key,
    account_id text    not null,
    revoked    boolean not null,
    data       jsonb   not null
);
create index sessions_account on sessions (account_id) where not revoked;

create table audit_log (
    seq         bigserial primary key,
    id          text        not null unique,
    at          timestamptz not null,
    actor_id    text,
    action      text        not null,
    target_type text,
    target_id   text,
    data        jsonb       not null
);
create index audit_log_target on audit_log (target_id, seq);
create index audit_log_actor on audit_log (actor_id, seq);
