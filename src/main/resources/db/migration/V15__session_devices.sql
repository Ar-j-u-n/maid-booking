-- What the app said about the phone behind each signed-in session (the X-Client-* and X-Install-Id headers), for the
-- admin portal's list of an account's devices. Columns on sessions, not a table of their own: a session is one
-- signed-in device, so the details are one-to-one with it, are read with it, and are deleted with it by the session
-- sweep (no second retention rule to keep). Written at sign-in and again at most every few minutes, with last_seen_at.
-- Every column is optional: older apps send nothing.

alter table sessions
    add column client_app       text,
    add column client_version   text,
    add column client_build     integer,
    add column client_platform  text,
    add column client_os        text,
    add column client_device    text,
    add column client_locale    text,
    add column client_time_zone text,
    add column install_id       text;

-- One install signed in to many accounts is worth spotting (shared phones, account farming).
create index sessions_install on sessions (install_id) where install_id is not null;
