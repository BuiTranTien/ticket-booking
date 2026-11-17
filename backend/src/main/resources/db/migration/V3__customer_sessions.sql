-- Customer access (ADR 0002): email and password sign-in and server-side sessions.
--
-- Emails are stored lower-case so sign-in matches them case-insensitively. The password is a
-- BCrypt hash; there is no registration or password recovery, so only the seed creates Customers.
alter table customer
    add column password_hash text not null,
    add constraint customer_email_is_lower_case check (email = lower(email));

-- One sign-in session: one browser's refresh token and the status every access token issued for
-- it is checked against. The refresh token itself is never stored, only its SHA-256 hash.
-- A session's expiry is fixed at sign-in (seven days later) and refreshing never moves it.
-- Logout sets revoked_at, which immediately rejects the session's refresh token and access tokens.
create table customer_session (
    id                 uuid        primary key,
    customer_id        bigint      not null references customer (id),
    refresh_token_hash bytea       not null unique,
    created_at         timestamptz not null,
    expires_at         timestamptz not null,
    revoked_at         timestamptz,
    constraint customer_session_expires_after_creation check (expires_at > created_at)
);

create index customer_session_customer on customer_session (customer_id);
