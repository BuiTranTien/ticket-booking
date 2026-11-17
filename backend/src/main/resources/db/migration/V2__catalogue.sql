-- Catalogue: what the seat map needs from a Seat and a Show (ADR 0001).
--
-- A Seat's row and number give its place on the seat map; its label (A1, B10, ...) stays the
-- name customers see and is always the row followed by the number.
alter table seat
    add column row_label   text    not null check (row_label ~ '^[A-Z]$'),
    add column seat_number integer not null check (seat_number > 0),
    add constraint seat_label_is_row_and_number check (label = row_label || seat_number),
    add constraint seat_position_key unique (venue_id, row_label, seat_number);

-- A Venue's Show times are local to it; the browser shows them in the Venue's time zone.
alter table venue
    add column time_zone text not null;

-- A Show occupies its Venue from its start until its end, and Shows at one Venue never overlap.
create extension if not exists btree_gist;

alter table show
    add column ends_at timestamptz not null,
    add constraint show_ends_after_start check (ends_at > starts_at),
    add constraint show_no_overlap_at_venue
        exclude using gist (venue_id with =, tstzrange(starts_at, ends_at) with &&);
