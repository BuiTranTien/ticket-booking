-- Accounts (ADR 0006, #41): every person who signs in is an Account with exactly one Role.
--
-- customer becomes account and customer_session becomes account_session. The customer_id columns
-- of hold, customer_order and the rest keep their name, because their owner is always a Customer;
-- a Session belongs to any Account, so its column becomes account_id.
alter table customer rename to account;
alter sequence customer_id_seq rename to account_id_seq;
alter index customer_pkey rename to account_pkey;
alter index customer_email_key rename to account_email_key;
alter table account rename constraint customer_email_is_lower_case to account_email_is_lower_case;

alter table customer_session rename to account_session;
alter table account_session rename column customer_id to account_id;
alter index customer_session_pkey rename to account_session_pkey;
alter index customer_session_refresh_token_hash_key rename to account_session_refresh_token_hash_key;
alter index customer_session_customer rename to account_session_account;
alter table account_session rename constraint customer_session_customer_id_fkey to account_session_account_id_fkey;
alter table account_session
    rename constraint customer_session_expires_after_creation to account_session_expires_after_creation;

-- A Role never changes (ADR 0006). Accounts that exist before this migration are Customers; they
-- had no name, so the part of their email before the @ stands in for it. locked_at marks an
-- Account an Admin has barred from signing in.
alter table account
    add column role       text,
    add column full_name  text,
    add column created_at timestamptz,
    add column locked_at  timestamptz;

update account set role = 'CUSTOMER', full_name = split_part(email, '@', 1), created_at = now();

alter table account
    alter column role set not null,
    alter column full_name set not null,
    alter column created_at set not null,
    add constraint account_role_check check (role in ('CUSTOMER', 'ORGANIZER', 'ADMIN')),
    add constraint account_full_name_not_blank check (btrim(full_name) <> ''),
    add constraint account_locked_after_creation check (locked_at is null or locked_at >= created_at);
