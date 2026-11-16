-- Core booking schema: only the tables and columns the shared SQL invariants
-- (docs/verification-cases.md) are written against. The features that own each table add what
-- they need with their own migrations (credentials, Hold revision, Show end time, Payment
-- Attempts and so on).
--
-- Reservation model. Expiry takes effect at the deadline by server time, without cleanup, so
-- "active" is never a stored state on its own:
--   * a Hold reserves its ShowSeats while status = 'ACTIVE', deadline > now and no Order has
--     been created from it;
--   * a Pending Order reserves its ShowSeats while status = 'PENDING' and deadline > now.
-- A ShowSeat's stored status only records the permanent state Sold.

create table seed_marker (
    id integer primary key check (id = 1)
);

create table customer (
    id    bigint generated always as identity primary key,
    email text   not null unique
);

create table venue (
    id   bigint generated always as identity primary key,
    name text not null unique
);

create table seat (
    id       bigint generated always as identity primary key,
    venue_id bigint not null references venue (id),
    label    text   not null,
    category text   not null check (category in ('STANDARD', 'PREMIUM')),
    unique (venue_id, label)
);

create table event (
    id   bigint generated always as identity primary key,
    name text not null
);

create table show (
    id        bigint generated always as identity primary key,
    event_id  bigint      not null references event (id),
    venue_id  bigint      not null references venue (id),
    starts_at timestamptz not null
);

create table show_seat (
    id      bigint generated always as identity primary key,
    show_id bigint not null references show (id),
    seat_id bigint not null references seat (id),
    price   bigint not null check (price > 0),
    status  text   not null default 'AVAILABLE' check (status in ('AVAILABLE', 'SOLD')),
    unique (show_id, seat_id)
);

create table hold (
    id          bigint generated always as identity primary key,
    customer_id bigint      not null references customer (id),
    show_id     bigint      not null references show (id),
    status      text        not null check (status in ('ACTIVE', 'CANCELLED')),
    deadline    timestamptz not null,
    created_at  timestamptz not null
);

create table hold_show_seat (
    hold_id      bigint not null references hold (id),
    show_seat_id bigint not null references show_seat (id),
    primary key (hold_id, show_seat_id)
);

create table customer_order (
    id          bigint generated always as identity primary key,
    customer_id bigint      not null references customer (id),
    hold_id     bigint      not null unique references hold (id),
    status      text        not null check (status in ('PENDING', 'PAID', 'EXPIRED', 'CANCELLED')),
    total       bigint      not null check (total > 0),
    deadline    timestamptz not null,
    created_at  timestamptz not null
);

create table order_show_seat (
    order_id     bigint not null references customer_order (id),
    show_seat_id bigint not null references show_seat (id),
    price        bigint not null check (price > 0),
    primary key (order_id, show_seat_id)
);

create table ticket (
    id           bigint generated always as identity primary key,
    order_id     bigint      not null references customer_order (id),
    show_seat_id bigint      not null unique references show_seat (id),
    code         text        not null unique,
    reference    text        not null unique,
    issued_at    timestamptz not null
);
