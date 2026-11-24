-- Richer catalogue (#39, ADR 0007): what the public catalogue shows and searches by.
--
-- An Event has a description, a Genre and an optional image URL, and is Draft or Published,
-- nothing else: "Past" is derived from its last Show's end and never stored, and there is no
-- cancelled state. Only Published Events appear in the public catalogue.
--
-- Events and Venues seeded before this migration stay public and get placeholder details (an
-- empty description, Genre Other, city and address "Unknown"); the defaults exist only for them
-- and are dropped, so every new row states its own values.
alter table event
    add column description text not null default '',
    add column genre       text not null default 'OTHER',
    add column image_url   text,
    add column status      text not null default 'PUBLISHED',
    add constraint event_genre_check check (genre in ('CONCERT', 'THEATRE', 'SPORTS', 'CONFERENCE', 'OTHER')),
    add constraint event_status_check check (status in ('DRAFT', 'PUBLISHED'));

alter table event
    alter column description drop default,
    alter column genre drop default,
    alter column status drop default;

-- A Venue is in a city at a street address; the catalogue filters by city.
alter table venue
    add column city    text not null default 'Unknown',
    add column address text not null default 'Unknown';

alter table venue
    alter column city drop default,
    alter column address drop default;
