-- Hold acquisition (ADR 0003).
--
-- request_id names the acquisition request that created a Hold. The browser sends the same id
-- when it retries a request whose response was lost, so a retry finds the Hold it already
-- created (in whatever state it is now) instead of creating another or extending the deadline.
alter table hold
    add column request_id uuid not null,
    add constraint hold_request_once_per_customer unique (customer_id, request_id);

-- Availability checks look up the Holds and Orders reserving a ShowSeat.
create index hold_show_seat_show_seat on hold_show_seat (show_seat_id);
create index order_show_seat_show_seat on order_show_seat (show_seat_id);
