-- The Payment Gateway of each Payment Attempt (ADR 0010).
--
-- The gateway is picked at startup, so an attempt records the one it was started on: only that
-- gateway may report its outcome, even after the configuration changes. Every earlier attempt was
-- paid through the mock gateway, where the Customer chooses the outcome.
alter table payment_attempt
    add column gateway text not null default 'MOCK' check (gateway in ('MOCK'));

alter table payment_attempt alter column gateway drop default;
