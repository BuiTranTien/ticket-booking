-- Payment Attempts (ADR 0005).
--
-- One try to pay a Pending Order's full locked total, settled by the mock gateway. An attempt is
-- Open until it is settled as Succeeded or Failed, or Rejected because its Order had expired or
-- been cancelled when the outcome was processed. Settled attempts never change again.
create table payment_attempt (
    id         bigint generated always as identity primary key,
    order_id   bigint      not null references customer_order (id),
    status     text        not null check (status in ('OPEN', 'SUCCEEDED', 'FAILED', 'REJECTED')),
    amount     bigint      not null check (amount > 0),
    created_at timestamptz not null,
    settled_at timestamptz,
    check ((status = 'OPEN') = (settled_at is null))
);

-- At most one open attempt per Order: creating one while one is open returns the open one.
create unique index payment_attempt_one_open_per_order on payment_attempt (order_id) where status = 'OPEN';

-- An Order is paid at most once.
create unique index payment_attempt_one_success_per_order on payment_attempt (order_id) where status = 'SUCCEEDED';
