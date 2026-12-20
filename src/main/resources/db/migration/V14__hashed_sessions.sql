-- Sessions keep only the SHA-256 of the secret each token carries (hex), never the secret or the token, in plain
-- columns. Tokens issued before this keep working: their secret was the old id, so hashing the old ids in place
-- (and the devices' copies of them) gives the ids those tokens now look up.

alter table sessions rename column id to token_hash;
alter table sessions
    add column role         text,
    add column created_at   timestamptz,
    add column expires_at   timestamptz,
    add column last_seen_at timestamptz,
    add column revoked_at   timestamptz;

update sessions set
    token_hash   = encode(sha256(convert_to(token_hash, 'UTF8')), 'hex'),
    role         = data ->> 'role',
    created_at   = (data ->> 'createdAt')::timestamptz,
    expires_at   = (data ->> 'expiresAt')::timestamptz,
    revoked_at   = (data ->> 'revokedAt')::timestamptz,
    last_seen_at = (data ->> 'createdAt')::timestamptz;

update devices set session_id = encode(sha256(convert_to(session_id, 'UTF8')), 'hex');

alter table sessions
    alter column role set not null,
    alter column created_at set not null,
    alter column expires_at set not null,
    drop column data;

-- The clean-up job deletes by expiry.
create index sessions_expiry on sessions (expires_at);
