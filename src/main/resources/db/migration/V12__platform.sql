-- Phones and tablets that get push notifications: one row per device token, owned by the session that registered it
-- (signing in on the device again moves it). A device stops getting pushes when its session ends.
create table devices (
    token         text        primary key,
    platform      text        not null,
    account_id    text        not null,
    session_id    text        not null,
    registered_at timestamptz not null
);
create index devices_account on devices (account_id);
