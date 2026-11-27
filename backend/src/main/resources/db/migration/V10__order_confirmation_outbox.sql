-- The Order Confirmation outbox (ADR 0008, #42).
--
-- The successful payment transaction (ADR 0005) inserts one row for its Order; the unique
-- order_id means a repeated or concurrent confirmation can never queue a second email. A
-- background sender delivers only committed rows. A row is Pending until it is Sent, or Failed
-- after five unsuccessful attempts; there is no resend. next_attempt_at is when a Pending row is
-- next due, pushed later after each failure.
create table order_confirmation_outbox (
    id              bigint generated always as identity primary key,
    order_id        bigint      not null unique references customer_order (id),
    status          text        not null check (status in ('PENDING', 'SENT', 'FAILED')),
    attempts        integer     not null default 0 check (attempts between 0 and 5),
    created_at      timestamptz not null,
    next_attempt_at timestamptz not null,
    sent_at         timestamptz,
    last_error      text,
    check ((status = 'SENT') = (sent_at is not null)),
    check (status <> 'FAILED' or attempts = 5)
);

-- The sender's poll: the Pending rows that are due, soonest first.
create index order_confirmation_outbox_due on order_confirmation_outbox (next_attempt_at) where status = 'PENDING';
